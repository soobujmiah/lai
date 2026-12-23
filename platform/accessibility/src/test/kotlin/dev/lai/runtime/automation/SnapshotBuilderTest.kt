package dev.lai.runtime.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotBuilderTest {

    private fun raw(
        text: String? = null,
        password: Boolean = false,
        children: List<RawNode> = emptyList(),
    ) = RawNode(
        className = "android.widget.TextView",
        viewId = "id/title",
        text = text,
        contentDescription = text,
        bounds = SerializableRect(1, 2, 3, 4),
        clickable = true,
        editable = false,
        scrollable = false,
        enabled = true,
        selected = false,
        password = password,
        children = children,
    )

    private fun build(root: RawNode) = SnapshotBuilder.build(root, "com.example", "Title", 42L)

    @Test
    fun smallTreeIsNotTruncatedAndPathsAreRecorded() {
        val root = raw(children = listOf(raw(text = "a"), raw(text = "b", children = listOf(raw(text = "c")))))
        val snapshot = build(root)
        assertFalse(snapshot.truncated)
        assertEquals(4, snapshot.nodes.size)
        assertEquals(emptyList<Int>(), snapshot.nodes[0].path)
        assertEquals(listOf(0), snapshot.nodes[1].path)
        assertEquals(listOf(1), snapshot.nodes[2].path)
        assertEquals(listOf(1, 0), snapshot.nodes[3].path)
        assertEquals("com.example", snapshot.packageName)
        assertEquals(42L, snapshot.capturedAtEpochMs)
    }

    @Test
    fun passwordNodesRedactTextAndDescriptionButKeepFlag() {
        val snapshot = build(raw(text = "secret", password = true))
        val node = snapshot.nodes.single()
        assertNull(node.text)
        assertNull(node.contentDescription)
        assertTrue(node.password)
    }

    @Test
    fun textIsBoundedAt500Chars() {
        val long = "x".repeat(600)
        val node = build(raw(text = long)).nodes.single()
        assertEquals(500, node.text!!.length)
        assertEquals(500, node.contentDescription!!.length)
    }

    @Test
    fun depthBeyondLimitTruncates() {
        var node = raw(text = "leaf")
        repeat(30) { node = raw(children = listOf(node)) }
        val snapshot = build(node)
        assertTrue(snapshot.truncated)
        // Depths 0..24 are kept; depth 25 hits the guard.
        assertEquals(SnapshotBuilder.MAX_DEPTH + 1, snapshot.nodes.size)
    }

    @Test
    fun nodeCapTruncatesAt400() {
        val root = raw(children = List(500) { raw(text = "child$it") })
        val snapshot = build(root)
        assertTrue(snapshot.truncated)
        assertEquals(SnapshotBuilder.MAX_NODES, snapshot.nodes.size)
    }

    @Test
    fun fieldsPassThroughUnchanged() {
        val node = build(raw(text = "hello")).nodes.single()
        assertEquals("android.widget.TextView", node.className)
        assertEquals("id/title", node.viewId)
        assertEquals(SerializableRect(1, 2, 3, 4), node.bounds)
        assertTrue(node.clickable)
        assertTrue(node.enabled)
    }
}
