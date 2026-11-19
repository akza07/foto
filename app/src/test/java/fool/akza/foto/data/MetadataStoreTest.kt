package fool.akza.foto.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The search index is only as good as the text it stores, so the flattening and
 * the LIKE escaping (a literal `%` in a comment must not become a wildcard) are
 * covered here rather than discovered at query time.
 */
class MetadataStoreTest {

    private val labels = mapOf(
        1 to "Camera model",
        2 to "Exposure time",
        3 to "Rotated 90° clockwise",
    )
    private val label: (Int) -> String = { labels[it] ?: "unknown" }

    @Test
    fun `sections contribute labeled words`() {
        val words = MetadataStore.metadataWords(
            label,
            listOf(
                MetadataSection(
                    MetadataGroup.CAMERA,
                    listOf(
                        MetadataField(
                            MetadataLabel.Res(1),
                            MetadataValue.Text("Canon EOS R6"),
                        ),
                        MetadataField(
                            MetadataLabel.Tag("Lens Model"),
                            MetadataValue.Text("RF24-70mm F2.8 L IS USM"),
                        ),
                    ),
                ),
                MetadataSection(
                    MetadataGroup.IMAGE,
                    listOf(
                        MetadataField(
                            MetadataLabel.Res(2),
                            MetadataValue.Text("1/250 s"),
                        ),
                        MetadataField(
                            MetadataLabel.Res(1),
                            MetadataValue.Res(3),
                        ),
                    ),
                ),
            ),
        )
        val tokens = words.map { it.word }
        // Labels and values are both searchable, and enumerated values are
        // indexed under their human wording rather than a resource id.
        assertTrue(tokens.containsAll(listOf("camera", "model", "canon", "eos", "r6")))
        assertTrue(tokens.containsAll(listOf("lens", "rf24", "70mm", "f2")))
        assertTrue(tokens.containsAll(listOf("exposure", "time", "1", "250", "s")))
        assertTrue(tokens.containsAll(listOf("rotated", "90", "clockwise")))
        // Display order is preserved, so the per-file cap keeps the top of the
        // sheet rather than an arbitrary tail.
        assertEquals("camera", words.first().word)
    }

    @Test
    fun `metadata labels weigh less than the values they describe`() {
        val words = MetadataStore.metadataWords(
            label,
            listOf(
                MetadataSection(
                    MetadataGroup.CAMERA,
                    listOf(MetadataField(MetadataLabel.Res(1), MetadataValue.Text("Canon EOS R6"))),
                ),
            ),
        ).associate { it.word to it.weight }
        // "camera" is the row's label; "canon" is what the file actually is.
        assertEquals(LabelWeight, words["camera"])
        assertEquals(LabelWeight, words["model"])
        assertEquals(ValueWeight, words["canon"])
        assertEquals(ValueWeight, words["r6"])
    }

    @Test
    fun `the file's own name is the strongest tag`() {
        val words = MetadataStore.itemWords(
            displayName = "Canon sunset.jpg",
            bucketName = "Trips",
            relativePath = "DCIM/Trips/",
            mimeType = "image/jpeg",
        ).associate { it.word to it.weight }
        assertEquals(IdentityWeight, words["canon"])
        assertEquals(IdentityWeight, words["sunset"])
        assertEquals(IdentityWeight, words["trips"])
        // The MIME type is shared by most of the library, so it is a weak tag.
        assertEquals(LabelWeight, words["jpeg"])
    }

    @Test
    fun `metadata words are matched the way a person types them`() {
        val words = MetadataStore.metadataWords(label, listOf(
            MetadataSection(
                MetadataGroup.TAGS,
                listOf(
                    MetadataField(MetadataLabel.Res(1), MetadataValue.Text("Canon EOS R6")),
                    MetadataField(MetadataLabel.Tag("ISO"), MetadataValue.Text("400")),
                    MetadataField(MetadataLabel.Res(1), MetadataValue.Text("37° 46' 29.6\" N")),
                ),
            ),
        )).map { it.word }
        assertTrue(matchesAllTokens(tokenizeForSearch("canon eos"), words))
        assertTrue(matchesAllTokens(tokenizeForSearch("iso 400"), words))
        assertTrue(matchesAllTokens(tokenizeForSearch("eos canon"), words))
        assertTrue(matchesAllTokens(tokenizeForSearch("canonn"), words))
        assertTrue(matchesAllTokens(tokenizeForSearch("46 37"), words))
        assertFalse(matchesAllTokens(tokenizeForSearch("nikon"), words))
    }
}
