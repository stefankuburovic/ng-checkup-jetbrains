package io.github.stefankuburovic.ngcheckup

/** One annotation, as the worker decided it (see worker/src/entries.ts). */
data class Entry(
    /** Relative to the analysed root, with forward slashes. */
    val path: String,
    /** Zero-based. */
    val line: Int,
    /** `warning`, `weak` or `info`. */
    val level: String,
    val message: String,
    val detail: String?,
    val checkId: String,
    val docsUrl: String,
) {
    companion object {
        /** The documentation of one area, by its check id. */
        fun docsFor(checkId: String) = "https://github.com/stefankuburovic/ng-checkup/blob/main/docs/checks.md#$checkId"
    }
}

/** One area of the report, for the tool window. */
data class Area(val id: String, val title: String, val grade: String, val summary: String)

/** The worker's answer to one analysis. */
data class AnalyseResult(
    /** Null when every area is `info`. */
    val score: Int?,
    val version: String,
    val configPath: String?,
    val areas: List<Area>,
    val entries: List<Entry>,
)

/** What the plugin shows: nothing yet, a run in progress (with the previous result, if any), a result, or why it failed. */
sealed interface CheckupState {
    data object Idle : CheckupState
    data class Running(val previous: AnalyseResult?) : CheckupState
    data class Done(val result: AnalyseResult) : CheckupState
    data class Failed(val message: String, val previous: AnalyseResult?) : CheckupState
}

/** The result to show in any state: the newest one there is. */
val CheckupState.result: AnalyseResult?
    get() = when (this) {
        CheckupState.Idle -> null
        is CheckupState.Running -> previous
        is CheckupState.Done -> result
        is CheckupState.Failed -> previous
    }
