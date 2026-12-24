package cat.receptari.app.domain.importer

import cat.receptari.app.domain.ai.AiClient
import cat.receptari.app.domain.ai.DraftRecipe
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/**
 * Website import, in the order the PRD requires: JSON-LD / microdata first, the model only
 * as a fallback (PRD §7, AGENTS.md §7).
 *
 * Most recipe sites publish schema.org metadata, so the common path costs nothing, is
 * instant, and is exact. The model is what happens when a page is just prose.
 */
class ImportRecipeFromWebsite @Inject constructor(
    private val webPageSource: WebPageSource,
    private val aiClient: AiClient,
) {
    suspend operator fun invoke(url: String): Result<DraftRecipe> {
        val page = webPageSource.load(url).getOrElse { return Result.failure(it) }

        return extract(page).map { draft ->
            draft.copy(
                originalLanguage = draft.originalLanguage ?: page.language,
                photo = page.imageUrl?.let { image ->
                    withTimeoutOrNull(PHOTO_TIMEOUT) { webPageSource.loadImage(image) }
                },
            )
        }
    }

    private suspend fun extract(page: WebPage): Result<DraftRecipe> {
        val structured = page.structured?.takeUnless { it.isEmpty }
        if (structured?.hasContent == true) return Result.success(structured)

        // Metadata with only a name has not answered the question, but it beats nothing if the
        // model cannot do better.
        val extracted = if (page.text.isBlank()) {
            Result.failure(ImportError.NoRecipeFound)
        } else {
            aiClient.extractFromWebContent(page.url, page.text)
        }
        val isUseful = extracted.getOrNull()?.isEmpty == false
        return if (isUseful || structured == null) extracted else Result.success(structured)
    }

    private companion object {
        /** The photo is a bonus; a slow image host must not hold the recipe back. */
        val PHOTO_TIMEOUT = 10.seconds
    }
}
