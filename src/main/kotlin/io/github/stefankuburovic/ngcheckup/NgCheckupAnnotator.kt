package io.github.stefankuburovic.ngcheckup

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile

/**
 * Puts each finding at its file and line, from the newest result the service
 * holds. It never runs ng-checkup itself: the service does, on open and on
 * save, and restarts the highlighting when a result arrives.
 */
class NgCheckupAnnotator : ExternalAnnotator<NgCheckupAnnotator.Info, NgCheckupAnnotator.Info>() {
    class Info(val entries: List<Entry>, val document: Document)

    override fun collectInformation(file: PsiFile): Info? {
        val virtualFile = file.virtualFile ?: return null
        val entries = NgCheckupService.getInstance(file.project).entriesFor(virtualFile)
        com.intellij.openapi.diagnostic.logger<NgCheckupAnnotator>().debug("ng-checkup: annotating ${virtualFile.path} (${file.language.id}): ${entries.size} entries")
        if (entries.isEmpty()) return null
        val document = PsiDocumentManager.getInstance(file.project).getDocument(file) ?: return null
        return Info(entries, document)
    }

    override fun doAnnotate(info: Info): Info = info

    override fun apply(file: PsiFile, info: Info, holder: AnnotationHolder) {
        val document = info.document
        for (entry in info.entries) {
            val builder = holder.newAnnotation(severityOf(entry.level), entry.message).tooltip(tooltipOf(entry))
            if (document.lineCount == 0 || entry.line >= document.lineCount) {
                builder.fileLevel().create()
                continue
            }
            val start = document.getLineStartOffset(entry.line)
            val end = document.getLineEndOffset(entry.line)
            // Underline the code on the line, not its indentation.
            val text = document.charsSequence
            var from = start
            while (from < end && text[from].isWhitespace()) from++
            builder.range(if (from < end) TextRange(from, end) else TextRange(start, end)).create()
        }
    }

    companion object {
        fun severityOf(level: String): HighlightSeverity = when (level) {
            "warning" -> HighlightSeverity.WARNING
            "weak" -> HighlightSeverity.WEAK_WARNING
            else -> HighlightSeverity.INFORMATION
        }

        /** The finding, why it matters, and a link to its check's documentation. Backticks become code. */
        fun tooltipOf(entry: Entry): String {
            val detail = entry.detail?.let { "<p>${code(it).replace("\n\n", "</p><p>")}</p>" } ?: ""
            return "<html><b>${code(entry.message)}</b>$detail<p><a href=\"${entry.docsUrl}\">ng-checkup: ${entry.checkId}</a></p></html>"
        }

        private fun code(text: String): String =
            StringUtil.escapeXmlEntities(text).replace(Regex("`([^`]+)`"), "<code>$1</code>")
    }
}
