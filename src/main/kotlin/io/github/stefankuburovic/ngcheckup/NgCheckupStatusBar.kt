package io.github.stefankuburovic.ngcheckup

import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.Consumer
import java.awt.Component
import java.awt.event.MouseEvent

class NgCheckupStatusBarFactory : StatusBarWidgetFactory {
    override fun getId(): String = ID
    override fun getDisplayName(): String = "ng-checkup score"
    override fun createWidget(project: Project): StatusBarWidget = NgCheckupStatusBarWidget(project)

    companion object {
        const val ID = "ngCheckupScore"
    }
}

/** "ng-checkup 72" in the status bar; a click opens the ng-checkup tool window. */
class NgCheckupStatusBarWidget(private val project: Project) : StatusBarWidget, StatusBarWidget.TextPresentation {
    private var statusBar: StatusBar? = null

    override fun ID(): String = NgCheckupStatusBarFactory.ID
    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
        project.messageBus.connect(this).subscribe(NgCheckupService.TOPIC, NgCheckupService.Listener { statusBar.updateWidget(ID()) })
    }

    override fun getText(): String = when (val state = NgCheckupService.getInstance(project).state) {
        CheckupState.Idle -> "ng-checkup"
        is CheckupState.Running -> "ng-checkup ${state.previous?.score ?: "…"} ⟳"
        is CheckupState.Done -> "ng-checkup ${state.result.score ?: "–"}"
        is CheckupState.Failed -> "ng-checkup ✕"
    }

    override fun getTooltipText(): String = when (val state = NgCheckupService.getInstance(project).state) {
        CheckupState.Idle -> "ng-checkup has not run yet"
        is CheckupState.Running -> "ng-checkup is checking the workspace"
        is CheckupState.Done -> summaryOf(state.result)
        is CheckupState.Failed -> "ng-checkup failed: ${state.message}"
    }

    override fun getAlignment(): Float = Component.CENTER_ALIGNMENT

    override fun getClickConsumer(): Consumer<MouseEvent> = Consumer {
        ToolWindowManager.getInstance(project).getToolWindow(NgCheckupToolWindowFactory.ID)?.show()
    }

    override fun dispose() {
        statusBar = null
    }

    companion object {
        fun summaryOf(result: AnalyseResult): String {
            val counts = result.entries.groupingBy { it.level }.eachCount()
            val score = result.score?.let { "Score $it/100" } ?: "No graded area"
            return "$score · ${counts["warning"] ?: 0} warnings, ${counts["weak"] ?: 0} notes · ng-checkup ${result.version}" +
                (result.configPath?.let { " · $it" } ?: "")
        }
    }
}
