package io.github.stefankuburovic.ngcheckup

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import java.nio.file.Files

/** Tools | ng-checkup | Run Again: forgets the cached facts and checks the whole workspace again. */
class RunAction : DumbAwareAction("Run Again", "Check the whole workspace again with ng-checkup", AllIcons.Actions.Refresh) {
    override fun actionPerformed(event: AnActionEvent) {
        NgCheckupService.getInstance(event.project ?: return).rerunFromScratch()
    }

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabled = event.project != null
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT
}

/** Tools | ng-checkup | Open HTML Report: ng-checkup's self-contained report page of the newest run, in the browser. */
class OpenReportAction : DumbAwareAction("Open HTML Report", "Open ng-checkup's HTML report of the newest run in the browser", AllIcons.General.Web) {
    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Rendering the ng-checkup report", false) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    val file = Files.createTempFile("ng-checkup-", ".html")
                    Files.writeString(file, NgCheckupService.getInstance(project).renderHtml())
                    BrowserUtil.browse(file.toUri())
                } catch (error: Exception) {
                    val message = (error.cause as? WorkerException)?.message ?: error.message ?: "The report could not be rendered."
                    NotificationGroupManager.getInstance().getNotificationGroup("ng-checkup")
                        .createNotification("ng-checkup", message, NotificationType.WARNING)
                        .notify(project)
                }
            }
        })
    }

    override fun update(event: AnActionEvent) {
        val project = event.project
        event.presentation.isEnabled = project != null && NgCheckupService.getInstance(project).state.result != null
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT
}
