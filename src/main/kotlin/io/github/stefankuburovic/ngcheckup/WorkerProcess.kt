package io.github.stefankuburovic.ngcheckup

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.diagnostic.logger
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * The Node process that runs ng-checkup (worker/src/worker.ts), spoken to in
 * JSON lines: one request per line on its stdin, one answer per line on its
 * stdout, matched by id. It stays alive between runs, so its analysis cache
 * makes a run after a save re-parse only the changed files.
 */
class WorkerProcess(private val node: String, private val script: Path) : AutoCloseable {
    private val log = logger<WorkerProcess>()
    private val gson = Gson()
    private val ids = AtomicInteger()
    private val pending = ConcurrentHashMap<Int, CompletableFuture<JsonElement?>>()
    private val process: Process = ProcessBuilder(node, script.toString())
        .directory(script.parent.toFile())
        .start()
    private val stdin = OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8)

    init {
        thread(name = "ng-checkup worker stdout", isDaemon = true) {
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).useLines { lines ->
                for (line in lines) {
                    if (line.isBlank()) continue
                    val answer = runCatching { JsonParser.parseString(line).asJsonObject }.getOrNull() ?: continue
                    val future = pending.remove(answer.get("id")?.asInt ?: -1) ?: continue
                    if (answer.get("ok")?.asBoolean == true) future.complete(answer.get("value"))
                    else future.completeExceptionally(WorkerException(answer.get("message")?.asString ?: "ng-checkup failed"))
                }
            }
            // The process ended: whatever is still waiting will never be answered.
            val error = WorkerException("The ng-checkup process stopped (exit code ${runCatching { process.exitValue() }.getOrNull()}).")
            pending.values.forEach { it.completeExceptionally(error) }
            pending.clear()
        }
        thread(name = "ng-checkup worker stderr", isDaemon = true) {
            BufferedReader(InputStreamReader(process.errorStream, StandardCharsets.UTF_8)).useLines { lines ->
                lines.forEach { log.info("worker: $it") }
            }
        }
    }

    val isAlive: Boolean get() = process.isAlive

    /** Sends one request; the future fails with [WorkerException] carrying ng-checkup's message. */
    fun request(type: String, fields: Map<String, Any?>): CompletableFuture<JsonElement?> {
        val id = ids.incrementAndGet()
        val future = CompletableFuture<JsonElement?>()
        pending[id] = future
        val message = JsonObject().apply {
            addProperty("id", id)
            addProperty("type", type)
            fields.forEach { (key, value) -> add(key, gson.toJsonTree(value)) }
        }
        try {
            synchronized(stdin) {
                stdin.write(gson.toJson(message))
                stdin.write("\n")
                stdin.flush()
            }
        } catch (error: Exception) {
            pending.remove(id)
            future.completeExceptionally(WorkerException("Could not reach the ng-checkup process: ${error.message}"))
        }
        return future
    }

    fun <T> parse(element: JsonElement?, type: Class<T>): T = gson.fromJson(element, type)

    /** Closing stdin lets the worker finish its last answer and end by itself; it is killed if it does not. */
    override fun close() {
        runCatching { stdin.close() }
        if (!process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
    }
}

/** A failure with a message meant for the user. */
class WorkerException(message: String) : RuntimeException(message)
