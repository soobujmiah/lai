package dev.lai.runtime.automation

import android.view.accessibility.AccessibilityNodeInfo

/**
 * One accessibility node copied into plain data before the Android node is
 * recycled. [SnapshotBuilder] turns a tree of these into a [ScreenSnapshot]:
 * password redaction, text bounding and the node/depth caps live there, pure
 * and unit-testable without Android classes.
 */
internal data class RawNode(
    val className: String?,
    val viewId: String?,
    val text: String?,
    val contentDescription: String?,
    val bounds: SerializableRect,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val enabled: Boolean,
    val selected: Boolean,
    val password: Boolean,
    val children: List<RawNode> = emptyList(),
)

/** Pure snapshot construction: caps, depth/node limits, password redaction. */
internal object SnapshotBuilder {
    const val MAX_NODES = 400
    const val MAX_DEPTH = 24
    const val MAX_TEXT_LENGTH = 500

    fun build(
        root: RawNode,
        packageName: String?,
        title: String?,
        capturedAtEpochMs: Long,
    ): ScreenSnapshot {
        val nodes = ArrayList<UiNode>(128)
        var truncated = false

        fun visit(node: RawNode, path: List<Int>, depth: Int) {
            if (nodes.size >= MAX_NODES || depth > MAX_DEPTH) {
                truncated = true
                return
            }
            nodes += UiNode(
                path = path,
                className = node.className,
                viewId = node.viewId,
                text = if (node.password) null else node.text?.take(MAX_TEXT_LENGTH),
                contentDescription = if (node.password) null else node.contentDescription?.take(MAX_TEXT_LENGTH),
                bounds = node.bounds,
                clickable = node.clickable,
                editable = node.editable,
                scrollable = node.scrollable,
                enabled = node.enabled,
                selected = node.selected,
                password = node.password,
            )
            for ((index, child) in node.children.withIndex()) {
                if (nodes.size >= MAX_NODES) {
                    truncated = true
                    return
                }
                visit(child, path + index, depth + 1)
            }
        }

        visit(root, emptyList(), 0)
        return ScreenSnapshot(
            packageName = packageName,
            windowTitle = title,
            capturedAtEpochMs = capturedAtEpochMs,
            truncated = truncated,
            nodes = nodes,
        )
    }
}

internal object NodeSnapshotter {

    fun capture(root: AccessibilityNodeInfo, packageName: String?, title: String?): ScreenSnapshot =
        SnapshotBuilder.build(
            root = collect(root, depth = 0),
            packageName = packageName,
            title = title,
            capturedAtEpochMs = System.currentTimeMillis(),
        )

    /** Android-side walk: copy fields, recurse, recycle each child after reading it. */
    private fun collect(node: AccessibilityNodeInfo, depth: Int): RawNode {
        if (depth > SnapshotBuilder.MAX_DEPTH) {
            // The builder refuses nodes past MAX_DEPTH anyway; stop descending
            // so a pathological tree cannot grow this copy without bound.
            return RawNode(
                className = null, viewId = null, text = null, contentDescription = null,
                bounds = SerializableRect(0, 0, 0, 0),
                clickable = false, editable = false, scrollable = false,
                enabled = false, selected = false, password = false,
            )
        }
        val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
        val children = ArrayList<RawNode>()
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            try {
                children += collect(child, depth + 1)
            } finally {
                @Suppress("DEPRECATION")
                child.recycle()
            }
        }
        return RawNode(
            className = node.className?.toString(),
            viewId = node.viewIdResourceName,
            text = node.text?.toString(),
            contentDescription = node.contentDescription?.toString(),
            bounds = SerializableRect(bounds.left, bounds.top, bounds.right, bounds.bottom),
            clickable = node.isClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            enabled = node.isEnabled,
            selected = node.isSelected,
            password = node.isPassword,
            children = children,
        )
    }
}
