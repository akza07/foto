package fool.akza.foto.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the destination browser's tree: the counts shown on each row,
 * case-insensitive folder merging, and the trail the breadcrumbs render.
 */
class FolderTreeTest {

    @Test
    fun `nested paths become nested folders with aggregated counts`() {
        val root = FolderTree.build(
            mapOf(
                "DCIM/Camera" to 10,
                "DCIM/Camera/Sub" to 2,
                "Pictures" to 3,
            ),
        )

        assertEquals(15, root.totalPhotoCount)
        assertEquals(listOf("DCIM", "Pictures"), root.children.map { it.name })

        val dcim = root.children.first()
        assertEquals("DCIM", dcim.path)
        assertEquals(0, dcim.directPhotoCount)
        assertEquals(12, dcim.totalPhotoCount)

        val camera = dcim.children.single()
        assertEquals("DCIM/Camera", camera.path)
        assertEquals(10, camera.directPhotoCount)
        assertEquals(12, camera.totalPhotoCount)
        assertEquals("DCIM/Camera/Sub", camera.children.single().path)
        assertEquals(2, camera.children.single().directPhotoCount)
    }

    @Test
    fun `folders merge case-insensitively and keep the first spelling`() {
        val root = FolderTree.build(
            mapOf(
                "DCIM/Camera" to 4,
                "dcim/camera" to 6,
            ),
        )

        val dcim = root.children.single()
        val camera = dcim.children.single()
        assertEquals("DCIM", dcim.name)
        assertEquals("DCIM/Camera", camera.path)
        assertEquals(10, camera.totalPhotoCount)
        assertEquals(10, root.totalPhotoCount)
    }

    @Test
    fun `blank paths and empty counts are ignored`() {
        val root = FolderTree.build(
            mapOf(
                "" to 5,
                "   " to 5,
                "/" to 5,
                "Pictures" to 0,
                "DCIM/Camera" to 1,
            ),
        )

        assertEquals(1, root.totalPhotoCount)
        assertEquals(listOf("DCIM"), root.children.map { it.name })
    }

    @Test
    fun `find walks the path case-insensitively`() {
        val root = FolderTree.build(mapOf("DCIM/Camera" to 1))

        assertEquals("DCIM/Camera", FolderTree.find(root, "dcim/camera")?.path)
        assertEquals("", FolderTree.find(root, "")?.path)
        assertNull(FolderTree.find(root, "DCIM/Nope"))
    }

    @Test
    fun `trail lists the root through to the current folder`() {
        val root = FolderTree.build(mapOf("DCIM/Camera/Holiday" to 1))

        val trail = FolderTree.trail(root, "DCIM/Camera/Holiday")

        assertEquals(listOf("", "DCIM", "DCIM/Camera", "DCIM/Camera/Holiday"), trail.map { it.path })
        assertTrue(FolderTree.trail(root, "DCIM/Nope").isEmpty())
        assertNotNull(FolderTree.trail(root, "").singleOrNull())
    }
}
