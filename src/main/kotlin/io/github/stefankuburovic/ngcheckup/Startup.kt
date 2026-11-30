package io.github.stefankuburovic.ngcheckup

import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent

/** The first analysis, once the project is open. */
class NgCheckupStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        val service = NgCheckupService.getInstance(project)
        service.scheduleAnalysis(0)
        // Changes on disk (a save, a branch switch, a generated file) trigger another run.
        project.messageBus.connect(service).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                val root = service.root?.path ?: return
                if (events.any { relevant(it.path, root) }) service.scheduleAnalysis()
            }
        })
    }

    companion object {
        private val SKIPPED = listOf("/node_modules/", "/.git/", "/dist/", "/.angular/", "/.nx/", "/coverage/", "/.idea/")

        /** A file under the root that is not a dependency, build output or IDE state. */
        fun relevant(path: String, root: String): Boolean {
            if (!path.startsWith("$root/")) return false
            val relative = path.substring(root.length)
            return SKIPPED.none { relative.contains(it) } && !relative.endsWith(".html~")
        }
    }
}
