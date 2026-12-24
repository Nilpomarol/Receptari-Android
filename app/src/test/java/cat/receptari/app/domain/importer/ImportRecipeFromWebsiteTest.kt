package cat.receptari.app.domain.importer

import cat.receptari.app.domain.ai.AiClient
import cat.receptari.app.domain.ai.AiError
import cat.receptari.app.domain.ai.DraftRecipe
import cat.receptari.app.domain.ai.DraftSection
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportRecipeFromWebsiteTest {

    private val full = DraftRecipe(
        title = "Truita",
        ingredientSections = listOf(DraftSection(lines = listOf("4 ous"))),
    )
    private val titleOnly = DraftRecipe(title = "Truita")
    private var modelCalls = 0

    private suspend fun import(
        structured: DraftRecipe?,
        model: Result<DraftRecipe> = Result.failure(AiError.NoApiKey),
        image: suspend () -> ByteArray? = { null },
    ): Result<DraftRecipe> {
        val pages = object : WebPageSource {
            override suspend fun load(url: String) = Result.success(
                WebPage(url, structured, text = "Truita\n4 ous", language = "ca", imageUrl = "https://x/a.jpg"),
            )

            override suspend fun loadImage(url: String) = image()
        }
        val ai = object : AiClient {
            override suspend fun testKey() = Result.success(Unit)
            override suspend fun extractFromText(text: String) = error("unused")
            override suspend fun extractFromImages(images: List<ByteArray>) = error("unused")
            override suspend fun extractFromWebContent(url: String, content: String) =
                model.also { modelCalls++ }
        }
        return ImportRecipeFromWebsite(pages, ai)("https://x")
    }

    @Test
    fun `complete metadata never reaches the model, and gains the page's language and photo`() = runTest {
        val draft = import(full, image = { byteArrayOf(1) }).getOrThrow()

        assertEquals(0, modelCalls)
        assertEquals("ca", draft.originalLanguage)
        assertArrayEquals(byteArrayOf(1), draft.photo)
    }

    @Test
    fun `the language the recipe itself gives wins`() = runTest {
        assertEquals("es", import(full.copy(originalLanguage = "es")).getOrThrow().originalLanguage)
    }

    @Test
    fun `metadata with only a title asks the model`() = runTest {
        val draft = import(titleOnly, model = Result.success(full)).getOrThrow()

        assertEquals(full.ingredientSections, draft.ingredientSections)
    }

    @Test
    fun `the title survives when the model cannot help`() = runTest {
        assertEquals("Truita", import(titleOnly).getOrThrow().title)
        assertEquals(AiError.NoApiKey, import(structured = null).exceptionOrNull())
    }

    @Test
    fun `a photo that never arrives does not hold the recipe back`() = runTest {
        val draft = import(full, image = { awaitCancellation() }).getOrThrow()

        assertEquals("Truita", draft.title)
        assertNull(draft.photo)
    }
}
