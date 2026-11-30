package io.github.stefankuburovic.ngcheckup

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterManager
import com.intellij.javascript.nodejs.interpreter.local.NodeJsLocalInterpreter
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.Alarm
import com.intellij.util.messages.Topic
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * One per project: owns the Node worker, runs the analysis in the background
 * after the project opens and after files change, and keeps the newest result
 * for the annotator, the status bar and the tool window.
 */
@Service(Service.Level.PROJECT)
class NgCheckupService(private val project: Project) : Disposable {
    private val log = logger<NgCheckupService>()
    private val alarm = Alarm(Alarm.ThreadToUse.POOLED_THREAD, this)
    private val lock = Any()
    private var worker: WorkerProcess? = null
    private var running = false
    private var rerun = false
    private var nodeWarningShown = false

    @Volatile
    var state: CheckupState = CheckupState.Idle
        private set

    /** The analysed folder: the project's base directory. */
    val root: VirtualFile? get() = project.guessProjectDir()

    /** The entries of one file, by its path relative to the root. */
    fun entriesFor(file: VirtualFile): List<Entry> {
        val base = root ?: return emptyList()
        val relative = VfsUtilCore.getRelativePath(file, base, '/') ?: return emptyList()
        return state.result?.entries?.filter { it.path == relative }.orEmpty()
    }

    /** Runs again shortly; changes that arrive together become one run. */
    fun scheduleAnalysis(delayMs: Long = 1500) {
        alarm.cancelAllRequests()
        alarm.addRequest({ analyse() }, delayMs)
    }

    /** Forgets the cached facts and runs from scratch, as after a branch switch. */
    fun rerunFromScratch() {
        val base = root?.path ?: return
        ApplicationManager.getApplication().executeOnPooledThread {
            runCatching { ensureWorker()?.request("reset", mapOf("root" to base))?.get(30, TimeUnit.SECONDS) }
            scheduleAnalysis(0)
        }
    }

    /** ng-checkup's HTML report of the newest result. */
    fun renderHtml(): String {
        val base = root?.path ?: throw WorkerException("The project has no folder to check.")
        val process = ensureWorker() ?: throw WorkerException("Node.js was not found.")
        return process.request("html", mapOf("root" to base)).get(60, TimeUnit.SECONDS)?.asString ?: ""
    }

    private fun analyse() {
        val base = root?.path ?: return
        if (!isAngularWorkspace(Path.of(base))) {
            log.info("ng-checkup: $base is not an Angular or AngularJS workspace; not checking it")
            return
        }
        synchronized(lock) {
            if (running) {
                rerun = true
                return
            }
            running = true
        }
        update(CheckupState.Running(state.result))
        try {
            val process = ensureWorker() ?: run {
                update(CheckupState.Failed("Node.js was not found. Set it in Settings | Languages & Frameworks | Node.js.", state.result))
                return
            }
            log.info("ng-checkup: checking $base")
            val answer = process.request("analyse", mapOf("root" to base, "offline" to true, "attributeSelectors" to false)).get(10, TimeUnit.MINUTES)
            val result = process.parse(answer, AnalyseResult::class.java)
            log.info("ng-checkup: score ${result.score}, ${result.entries.size} annotations")
            update(CheckupState.Done(result))
        } catch (error: Exception) {
            val cause = (error.cause as? WorkerException) ?: error
            log.warn("ng-checkup: the check failed", error)
            update(CheckupState.Failed(cause.message ?: "ng-checkup failed.", state.result))
        } finally {
            val again = synchronized(lock) {
                running = false
                rerun.also { rerun = false }
            }
            if (again) scheduleAnalysis(0)
        }
    }

    private fun update(next: CheckupState) {
        state = next
        ApplicationManager.getApplication().invokeLater({
            if (project.isDisposed) return@invokeLater
            project.messageBus.syncPublisher(TOPIC).stateChanged(next)
            // The annotator reads the newest result when the daemon runs again.
            if (next is CheckupState.Done) DaemonCodeAnalyzer.getInstance(project).restart()
        }, project.disposed)
    }

    /** The running worker, started on first use and again if it died; null without Node.js. */
    private fun ensureWorker(): WorkerProcess? = synchronized(lock) {
        worker?.takeIf { it.isAlive }?.let { return it }
        worker?.close()
        val node = findNode() ?: run {
            warnNoNode()
            return null
        }
        val script = workerScript()
        log.info("ng-checkup: starting $node $script")
        WorkerProcess(node, script).also { worker = it }
    }

    /** The Node.js set for the project in the IDE, else `node` on the PATH. */
    private fun findNode(): String? {
        val configured = runCatching {
            NodeJsLocalInterpreter.tryCast(NodeJsInterpreterManager.getInstance(project).interpreter)?.interpreterSystemDependentPath
        }.getOrNull()
        if (!configured.isNullOrBlank() && Files.isExecutable(Path.of(configured))) return configured
        return PathEnvironmentVariableUtil.findInPath("node")?.absolutePath
    }

    private fun warnNoNode() {
        if (nodeWarningShown) return
        nodeWarningShown = true
        NotificationGroupManager.getInstance().getNotificationGroup("ng-checkup")
            .createNotification("ng-checkup needs Node.js", "Set a Node.js interpreter in Settings | Languages &amp; Frameworks | Node.js, then run Tools | ng-checkup | Run Again.", NotificationType.WARNING)
            .notify(project)
    }

    override fun dispose() {
        synchronized(lock) {
            worker?.close()
            worker = null
        }
    }

    companion object {
        val TOPIC: Topic<Listener> = Topic.create("ng-checkup state", Listener::class.java)

        fun getInstance(project: Project): NgCheckupService = project.getService(NgCheckupService::class.java)

        /** worker.cjs, shipped in the plugin's folder next to its jars (see build.gradle.kts). */
        fun workerScript(): Path {
            val plugin = PluginManagerCore.getPlugin(PluginId.getId("io.github.stefankuburovic.ng-checkup"))
                ?: throw WorkerException("The ng-checkup plugin folder was not found.")
            return plugin.pluginPath.resolve("worker").resolve("worker.cjs")
        }

        /**
         * Runs only where ng-checkup has something to say: an Angular CLI or Nx
         * workspace, or a package.json that depends on Angular or AngularJS, so
         * a React or plain Node project is left alone.
         */
        fun isAngularWorkspace(root: Path): Boolean {
            if (listOf("angular.json", "nx.json", "project.json").any { Files.exists(root.resolve(it)) }) return true
            val packageJson = root.resolve("package.json")
            if (!Files.exists(packageJson)) return false
            val text = runCatching { Files.readString(packageJson) }.getOrDefault("")
            return text.contains("\"@angular/core\"") || text.contains("\"angular\"")
        }
    }

    fun interface Listener {
        fun stateChanged(state: CheckupState)
    }
}
