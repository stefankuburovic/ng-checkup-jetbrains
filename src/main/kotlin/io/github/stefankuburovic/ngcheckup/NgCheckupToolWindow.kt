package io.github.stefankuburovic.ngcheckup

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.TreeSpeedSearch
import com.intellij.ui.components.JBLabel
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.HTMLEditorKitBuilder
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.WrapLayout
import com.intellij.util.ui.tree.TreeUtil
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.FlowLayout
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.Icon
import javax.swing.JEditorPane
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.event.HyperlinkEvent
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath

class NgCheckupToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = NgCheckupPanel(project)
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(panel, "", false).apply { setDisposer(panel) })
    }

    companion object {
        const val ID = "ng-checkup"
    }
}

/** A finding with every location the report gave it: what the tree shows under an area. */
data class FindingGroup(val checkId: String, val message: String, val level: String, val detail: String?, val docsUrl: String, val locations: List<Entry>)

/** What a tree node stands for; the renderer and the details pane switch on it. */
sealed interface Node {
    /** Stable across runs, to keep what was expanded expanded. */
    val key: String

    data class AreaNode(val area: Area, val findings: Int) : Node {
        override val key = "area:${area.id}"
    }

    data class FindingNode(val finding: FindingGroup) : Node {
        override val key = "finding:${finding.checkId}:${finding.message}"
    }

    data class FileNode(val path: String, val count: Int) : Node {
        override val key = "file:$path"
    }

    /** One location; `showMessage` in the by-file view, where the line alone does not say what it is. */
    data class LocationNode(val entry: Entry, val showMessage: Boolean) : Node {
        override val key = "loc:${entry.checkId}:${entry.message}:${entry.path}:${entry.line}"
    }
}

/**
 * The ng-checkup tool window: the score and every graded area on top (a click
 * shows only that area), the findings as a tree by area (or by file) on the
 * left, and the selected finding's explanation on the right.
 */
class NgCheckupPanel(private val project: Project) : SimpleToolWindowPanel(false, true), Disposable {
    private val settings = PropertiesComponent.getInstance(project)
    private var byFile = settings.getBoolean(BY_FILE, false)
    private var showNotes = settings.getBoolean(SHOW_NOTES, true)
    private var showInfo = settings.getBoolean(SHOW_INFO, true)
    private var areaFilter: String? = null

    private val scoreLabel = JBLabel().apply { font = JBUI.Fonts.label(16f).asBold() }
    private val summaryLabel = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }
    /** One row: the score, the counts, then only the areas that need attention; it wraps on a narrow window. */
    private val headerRow = JPanel(WrapLayout(FlowLayout.LEFT, JBUI.scale(12), JBUI.scale(2)))
    private val root = DefaultMutableTreeNode()
    private val model = DefaultTreeModel(root)
    private val tree = Tree(model)
    private val details = JEditorPane().apply {
        editorKit = HTMLEditorKitBuilder.simple()
        isEditable = false
        border = JBUI.Borders.empty(8, 10)
        addHyperlinkListener { if (it.eventType == HyperlinkEvent.EventType.ACTIVATED) BrowserUtil.browse(it.url ?: return@addHyperlinkListener) }
    }

    init {
        tree.isRootVisible = false
        tree.showsRootHandles = true
        tree.cellRenderer = Renderer()
        TreeSpeedSearch.installOn(tree, true) { path -> textOf(path.lastPathComponent) }
        tree.addTreeSelectionListener { showDetails(selectedNode()) }
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                if (event.clickCount == 2) open(selectedNode())
            }
        })
        tree.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(event: KeyEvent) {
                if (event.keyCode == KeyEvent.VK_ENTER) open(selectedNode())
            }
        })

        val header = JPanel(BorderLayout()).apply {
            border = JBUI.Borders.compound(JBUI.Borders.customLineBottom(JBColor.border()), JBUI.Borders.empty(4, 4))
            add(headerRow, BorderLayout.CENTER)
        }
        headerRow.add(scoreLabel)
        headerRow.add(summaryLabel)
        val splitter = OnePixelSplitter(false, "ngCheckup.splitter", 0.6f).apply {
            firstComponent = ScrollPaneFactory.createScrollPane(tree, true)
            secondComponent = ScrollPaneFactory.createScrollPane(details, true)
        }
        setContent(JPanel(BorderLayout()).apply {
            add(header, BorderLayout.NORTH)
            add(splitter, BorderLayout.CENTER)
        })
        toolbar = ActionManager.getInstance().createActionToolbar("ngCheckup", toolbarActions(), false).apply { targetComponent = this@NgCheckupPanel }.component

        project.messageBus.connect(this).subscribe(NgCheckupService.TOPIC, NgCheckupService.Listener { show(it) })
        show(NgCheckupService.getInstance(project).state)
    }

    private fun toolbarActions() = DefaultActionGroup().apply {
        val actions = ActionManager.getInstance()
        listOfNotNull(actions.getAction("ngCheckup.Run"), actions.getAction("ngCheckup.OpenReport")).forEach(::add)
        add(Separator.getInstance())
        add(toggle("Group by File", "Show the findings by file instead of by area", AllIcons.Actions.GroupByFile, { byFile }) { byFile = it; settings.setValue(BY_FILE, it, false) })
        add(toggle("Show Notes", "Show low-severity findings", AllIcons.General.Information, { showNotes }) { showNotes = it; settings.setValue(SHOW_NOTES, it, true) })
        add(toggle("Show Info", "Show notes about the run itself", AllIcons.General.Note, { showInfo }) { showInfo = it; settings.setValue(SHOW_INFO, it, true) })
        add(Separator.getInstance())
        add(object : DumbAwareAction("Expand All", null, AllIcons.Actions.Expandall) {
            override fun actionPerformed(event: AnActionEvent) = TreeUtil.expandAll(tree)
        })
        add(object : DumbAwareAction("Collapse All", null, AllIcons.Actions.Collapseall) {
            override fun actionPerformed(event: AnActionEvent) = TreeUtil.collapseAll(tree, 0)
        })
    }

    private fun toggle(text: String, description: String, icon: Icon, get: () -> Boolean, set: (Boolean) -> Unit) =
        object : ToggleAction(text, description, icon), DumbAware {
            override fun isSelected(event: AnActionEvent) = get()
            override fun setSelected(event: AnActionEvent, state: Boolean) {
                set(state)
                rebuild()
            }

            override fun getActionUpdateThread() = ActionUpdateThread.EDT
        }

    private fun show(state: CheckupState) {
        val result = state.result
        scoreLabel.text = when {
            result == null && state is CheckupState.Running -> "Checking…"
            result == null -> "ng-checkup"
            else -> result.score?.let { "$it/100" } ?: "No graded area"
        }
        summaryLabel.text = when (state) {
            CheckupState.Idle -> "runs when the project opens and after each save"
            is CheckupState.Running -> "checking the workspace…"
            is CheckupState.Failed -> "failed: ${state.message}"
            is CheckupState.Done -> countsOf(state.result)
        }
        summaryLabel.foreground = if (state is CheckupState.Failed) JBColor.RED else UIUtil.getContextHelpForeground()
        if (result != null) {
            showAreas(result)
            rebuild()
        }
    }

    private fun countsOf(result: AnalyseResult): String {
        val counts = result.entries.groupingBy { it.level }.eachCount()
        scoreLabel.toolTipText = "ng-checkup ${result.version}" + (result.configPath?.let { " · $it" } ?: "")
        return "${counts["warning"] ?: 0} warnings · ${counts["weak"] ?: 0} notes"
    }

    /**
     * After the score: the areas graded poor or fair, worst first, each a link
     * that shows only that area (a second click shows all again), and the good
     * ones as one quiet count whose tooltip names them. The tree has every
     * area with its grade anyway.
     */
    private fun showAreas(result: AnalyseResult) {
        while (headerRow.componentCount > 2) headerRow.remove(2)
        val graded = result.areas.filter { it.grade != "info" }
        for (area in graded.filter { it.grade == "poor" || it.grade == "fair" }.sortedBy { gradeRank(it.grade) }) {
            val color = hex(gradeColor(area.grade))
            val selected = areaFilter == area.id
            val title = StringUtil.escapeXmlEntities(area.title).let { if (selected) "<b>$it</b>" else it }
            headerRow.add(JBLabel("<html><font color='$color'>●</font> $title <font color='$color'>${area.grade}</font></html>").apply {
                toolTipText = "<html>${StringUtil.escapeXmlEntities(area.summary)}<br><i>${if (selected) "Click to show every area again." else "Click to show only this area."}</i></html>"
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                addMouseListener(object : MouseAdapter() {
                    override fun mouseClicked(event: MouseEvent) {
                        areaFilter = if (areaFilter == area.id) null else area.id
                        showAreas(result)
                        rebuild()
                    }
                })
            })
        }
        val good = graded.filter { it.grade == "good" }
        if (good.isNotEmpty()) {
            headerRow.add(JBLabel("<html><font color='${hex(gradeColor("good"))}'>●</font> ${good.size} good</html>").apply {
                foreground = UIUtil.getContextHelpForeground()
                toolTipText = "<html>${good.joinToString("<br>") { StringUtil.escapeXmlEntities(it.title) }}</html>"
            })
        }
        headerRow.revalidate()
        headerRow.repaint()
    }

    /** Rebuilds the tree from the newest result and the current toggles, keeping what was expanded and selected. */
    private fun rebuild() {
        val result = NgCheckupService.getInstance(project).state.result ?: return
        val expanded = TreeUtil.collectExpandedUserObjects(tree).mapNotNull { (it as? Node)?.key }.toSet()
        val selectedKey = selectedNode()?.key
        root.removeAllChildren()
        val visible = result.entries.filter { entry ->
            (entry.level != "weak" || showNotes) && (entry.level != "info" || showInfo) && (areaFilter == null || entry.checkId == areaFilter)
        }
        if (byFile) {
            for ((path, entries) in visible.groupBy { it.path }.toSortedMap()) {
                val fileNode = DefaultMutableTreeNode(Node.FileNode(path, entries.size))
                entries.sortedWith(compareBy({ it.line }, { rank(it.level) })).forEach { fileNode.add(DefaultMutableTreeNode(Node.LocationNode(it, true))) }
                root.add(fileNode)
            }
        } else {
            val areas = result.areas.associateBy { it.id }
            val byArea = visible.groupBy { it.checkId }
            for (area in result.areas.sortedBy { gradeRank(it.grade) }) {
                val entries = byArea[area.id] ?: continue
                val findings = entries.groupBy { it.message }.map { (message, locations) ->
                    val first = locations.first()
                    FindingGroup(first.checkId, message, first.level, first.detail, first.docsUrl, locations)
                }.sortedWith(compareBy({ rank(it.level) }, { -it.locations.size }))
                val areaNode = DefaultMutableTreeNode(Node.AreaNode(areas.getValue(area.id), findings.size))
                for (finding in findings) {
                    val findingNode = DefaultMutableTreeNode(Node.FindingNode(finding))
                    finding.locations.sortedWith(compareBy({ it.path }, { it.line })).forEach { findingNode.add(DefaultMutableTreeNode(Node.LocationNode(it, false))) }
                    areaNode.add(findingNode)
                }
                root.add(areaNode)
            }
        }
        model.reload()
        if (expanded.isEmpty()) {
            // First view: every area (or file) open one level, so the findings show.
            for (index in 0 until root.childCount) tree.expandPath(TreePath(arrayOf(root, root.getChildAt(index))))
        } else {
            TreeUtil.treeNodeTraverser(root).forEach { node ->
                val treeNode = node as? DefaultMutableTreeNode ?: return@forEach
                if ((treeNode.userObject as? Node)?.key in expanded) tree.expandPath(TreePath(treeNode.path))
            }
        }
        val reselect = TreeUtil.treeNodeTraverser(root).firstOrNull { ((it as? DefaultMutableTreeNode)?.userObject as? Node)?.key == selectedKey } as? DefaultMutableTreeNode
        if (reselect != null) TreeUtil.selectPath(tree, TreePath(reselect.path)) else showDetails(null)
    }

    private fun selectedNode(): Node? = (tree.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject as? Node

    private fun showDetails(node: Node?) {
        val result = NgCheckupService.getInstance(project).state.result
        details.text = when (node) {
            null -> "<html><body><p style='color:gray'>${if (result == null) "No result yet." else "Select a finding to see why it matters and how to fix it."}</p></body></html>"
            is Node.AreaNode -> "<html><body><h3>${esc(node.area.title)}: <font color='${hex(gradeColor(node.area.grade))}'>${node.area.grade}</font></h3><p>${code(node.area.summary)}</p><p><a href='${Entry.docsFor(node.area.id)}'>How this area is checked</a></p></body></html>"
            is Node.FindingNode -> findingHtml(node.finding.message, node.finding.level, node.finding.detail, node.finding.docsUrl, node.finding.locations.size)
            is Node.LocationNode -> findingHtml(node.entry.message, node.entry.level, node.entry.detail, node.entry.docsUrl, null)
            is Node.FileNode -> "<html><body><h3>${esc(node.path)}</h3><p>${node.count} finding${if (node.count == 1) "" else "s"}. Double-click a line to open it.</p></body></html>"
        }
        details.caretPosition = 0
    }

    private fun findingHtml(message: String, level: String, detail: String?, docsUrl: String, locations: Int?): String {
        val severity = when (level) {
            "warning" -> "Warning"
            "weak" -> "Note"
            else -> "Info"
        }
        val where = locations?.let { "<p style='color:gray'>$it location${if (it == 1) "" else "s"}. Double-click one to open it.</p>" } ?: ""
        val body = detail?.split("\n\n")?.joinToString("") { "<p>${code(it)}</p>" } ?: ""
        return "<html><body><p style='color:gray'>$severity</p><h3>${code(message)}</h3>$body$where<p><a href='$docsUrl'>Documentation of this check</a></p></body></html>"
    }

    private fun open(node: Node?) {
        val entry = when (node) {
            is Node.LocationNode -> node.entry
            is Node.FindingNode -> node.finding.locations.singleOrNull() ?: return
            else -> return
        }
        val file = NgCheckupService.getInstance(project).root?.findFileByRelativePath(entry.path) ?: return
        OpenFileDescriptor(project, file, entry.line, 0).navigate(true)
    }

    private inner class Renderer : ColoredTreeCellRenderer() {
        override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
            when (val node = (value as? DefaultMutableTreeNode)?.userObject as? Node) {
                is Node.AreaNode -> {
                    icon = AllIcons.Nodes.Folder
                    append(node.area.title, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                    append("  ${node.area.grade}", SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, gradeColor(node.area.grade)))
                    append("  ${node.findings}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
                is Node.FindingNode -> {
                    icon = iconOf(node.finding.level)
                    append(node.finding.message.removeSuffix(" (${areaTitle(node.finding.checkId)})").replace("`", ""))
                    append("  ${node.finding.locations.size}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
                is Node.FileNode -> {
                    icon = AllIcons.FileTypes.Any_type
                    append(node.path)
                    append("  ${node.count}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
                is Node.LocationNode -> {
                    if (node.showMessage) {
                        icon = iconOf(node.entry.level)
                        append("${node.entry.line + 1}  ", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                        append(node.entry.message.replace("`", ""))
                    } else {
                        icon = AllIcons.FileTypes.Any_type
                        append(node.entry.path)
                        append(":${node.entry.line + 1}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    }
                }
                null -> Unit
            }
        }
    }

    private fun areaTitle(checkId: String): String =
        NgCheckupService.getInstance(project).state.result?.areas?.firstOrNull { it.id == checkId }?.title ?: ""

    private fun textOf(value: Any?): String = when (val node = (value as? DefaultMutableTreeNode)?.userObject as? Node) {
        is Node.AreaNode -> node.area.title
        is Node.FindingNode -> node.finding.message
        is Node.FileNode -> node.path
        is Node.LocationNode -> "${node.entry.path}:${node.entry.line + 1} ${node.entry.message}"
        null -> ""
    }

    override fun dispose() = Unit

    companion object {
        private const val BY_FILE = "ngCheckup.byFile"
        private const val SHOW_NOTES = "ngCheckup.showNotes"
        private const val SHOW_INFO = "ngCheckup.showInfo"

        fun iconOf(level: String): Icon = when (level) {
            "warning" -> AllIcons.General.Warning
            "weak" -> AllIcons.General.Information
            else -> AllIcons.General.Note
        }

        fun rank(level: String): Int = when (level) {
            "warning" -> 0
            "weak" -> 1
            else -> 2
        }

        fun gradeRank(grade: String): Int = when (grade) {
            "poor" -> 0
            "fair" -> 1
            "good" -> 2
            else -> 3
        }

        fun gradeColor(grade: String): JBColor = when (grade) {
            "good" -> JBColor(0x3E8E41, 0x5FB865)
            "fair" -> JBColor(0xB76E00, 0xE0A133)
            "poor" -> JBColor(0xC73E3E, 0xE06C6C)
            else -> JBColor.GRAY
        }

        fun hex(color: JBColor): String = "#%06x".format(color.rgb and 0xFFFFFF)

        private fun esc(text: String) = StringUtil.escapeXmlEntities(text)

        private fun code(text: String) = esc(text).replace(Regex("`([^`]+)`"), "<code>$1</code>")
    }
}
