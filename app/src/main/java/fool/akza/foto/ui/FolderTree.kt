package fool.akza.foto.ui

/**
 * One folder in the destination browser's tree.
 *
 * The browser navigates the same canonical relative paths the gallery groups
 * by ("DCIM/Camera"), so a top-level folder with no photos of its own still
 * exists as soon as something below it does — that is what lets the user pick
 * "DCIM" even though every photo lives in "DCIM/Camera".
 */
internal data class FolderNode(
    val name: String,
    /** Canonical relative path; empty for the root ("All folders"). */
    val path: String,
    /** Photos directly inside this folder. */
    val directPhotoCount: Int,
    /** Photos directly inside this folder *or* anywhere below it. */
    val totalPhotoCount: Int,
    val children: List<FolderNode> = emptyList(),
)

/**
 * Builds and walks the destination browser's folder tree.
 *
 * Pure on purpose: the browser's navigation (which level, which trail) is the
 * only state worth testing, and it is testable without Compose or a device.
 */
internal object FolderTree {

    /**
     * Folds [photoCounts] — canonical relative folder path to the number of
     * photos it directly holds — into a sorted tree.
     *
     * Segments merge case-insensitively ("DCIM/Camera" and "dcim/camera" are
     * one folder), keeping the spelling seen first; the gallery already treats
     * folder keys as case-insensitive, so the browser must not fork them into
     * twins. Blank paths, blank segments and non-positive counts are ignored.
     */
    fun build(photoCounts: Map<String, Int>): FolderNode {
        val root = MutableNode(name = "", path = "")
        for ((rawPath, count) in photoCounts) {
            if (count <= 0) continue
            val parts = rawPath.split('/').filter { it.isNotBlank() }
            if (parts.isEmpty()) continue
            root.totalPhotoCount += count
            var node = root
            for (part in parts) {
                val child = node.children.getOrPut(part.lowercase()) {
                    MutableNode(
                        name = part,
                        path = if (node.path.isEmpty()) part else "${node.path}/$part",
                    )
                }
                child.totalPhotoCount += count
                node = child
            }
            node.directPhotoCount += count
        }
        return freeze(root)
    }

    /** The node at [path], case-insensitively; the root for a blank [path]. */
    fun find(root: FolderNode, path: String): FolderNode? {
        val parts = path.split('/').filter { it.isNotBlank() }
        var node = root
        for (part in parts) {
            node = node.children.firstOrNull { it.name.equals(part, ignoreCase = true) }
                ?: return null
        }
        return node
    }

    /**
     * The ancestors of [path] from the root down to the node itself — one
     * breadcrumb per level. Empty when [path] is not in the tree.
     */
    fun trail(root: FolderNode, path: String): List<FolderNode> {
        val parts = path.split('/').filter { it.isNotBlank() }
        val trail = ArrayList<FolderNode>(parts.size + 1)
        trail += root
        var node = root
        for (part in parts) {
            node = node.children.firstOrNull { it.name.equals(part, ignoreCase = true) }
                ?: return emptyList()
            trail += node
        }
        return trail
    }

    private class MutableNode(val name: String, val path: String) {
        var directPhotoCount = 0
        var totalPhotoCount = 0
        val children = LinkedHashMap<String, MutableNode>()
    }

    private fun freeze(node: MutableNode): FolderNode = FolderNode(
        name = node.name,
        path = node.path,
        directPhotoCount = node.directPhotoCount,
        totalPhotoCount = node.totalPhotoCount,
        children = node.children.values
            .map(::freeze)
            .sortedBy { it.name.lowercase() },
    )
}
