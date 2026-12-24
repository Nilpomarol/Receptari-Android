package cat.receptari.app.ui.detail

import androidx.lifecycle.SavedStateHandle
import cat.receptari.app.domain.ai.RecipeLanguage
import cat.receptari.app.domain.ai.TranslationRequest
import cat.receptari.app.domain.ai.TranslationResult
import cat.receptari.app.domain.ai.RecipeTranslator
import cat.receptari.app.domain.model.CookEvent
import cat.receptari.app.domain.model.CookingTimer
import cat.receptari.app.domain.model.Recipe
import cat.receptari.app.domain.model.RecipeQuery
import cat.receptari.app.domain.model.RecipeSummary
import cat.receptari.app.domain.model.Folder
import cat.receptari.app.domain.model.FolderColor
import cat.receptari.app.domain.model.FolderIcon
import cat.receptari.app.domain.model.FolderSummary
import cat.receptari.app.domain.model.Tag
import cat.receptari.app.domain.repository.CookHistoryRepository
import cat.receptari.app.domain.repository.CookingTimerRepository
import cat.receptari.app.domain.repository.FolderRepository
import cat.receptari.app.domain.repository.ImageStore
import cat.receptari.app.domain.repository.RecipeRepository
import cat.receptari.app.domain.repository.RecipeTranslationRepository
import cat.receptari.app.domain.repository.RecipeTransferRepository
import cat.receptari.app.domain.repository.TagRepository
import cat.receptari.app.domain.transfer.RecipeTransferArchive
import cat.receptari.app.domain.transfer.RecipeTransferResult
import cat.receptari.app.domain.translation.RecipeTranslationVariant
import cat.receptari.app.domain.translation.TranslateRecipe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeDetailTranslationTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `selecting a new language saves it without opening an editor`() = runTest {
        val recipeRepository = FakeRecipeRepository(sourceRecipe())
        val translations = FakeTranslationRepository()
        val ai = FakeTranslator()
        val viewModel = detailViewModel(recipeRepository, translations, ai)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        runCurrent()

        viewModel.onEvent(RecipeDetailEvent.Translate(RecipeLanguage.CATALAN))
        runCurrent()

        assertEquals("Pa amb oli", recipeRepository.saved!!.title)
        assertEquals("ca", recipeRepository.saved!!.displayLanguage)
        assertEquals(RecipeDetailEffect.TranslationApplied, viewModel.effects.first())
        assertTrue(RecipeLanguage.CATALAN in viewModel.uiState.value.translatedLanguages)
    }

    @Test
    fun `a rating given while translating survives the translation`() = runTest {
        val recipes = FakeRecipeRepository(sourceRecipe())
        translateWhile(recipes) { recipes.update(RECIPE_ID) { it.copy(rating = 4) } }

        assertEquals("Pa amb oli", recipes.saved!!.title)
        assertEquals(4, recipes.saved!!.rating)
    }

    @Test
    fun `an edit made while translating is not overwritten by the old wording`() = runTest {
        val recipes = FakeRecipeRepository(sourceRecipe())
        val viewModel = translateWhile(recipes) {
            recipes.update(RECIPE_ID) { it.copy(title = "Garlic toast") }
        }

        assertEquals("Garlic toast", recipes.saved!!.title)
        assertTrue(viewModel.effects.first() is RecipeDetailEffect.TranslationFailed)
    }

    private fun TestScope.translateWhile(
        recipes: FakeRecipeRepository,
        change: suspend () -> Unit,
    ): RecipeDetailViewModel {
        val viewModel = detailViewModel(recipes, FakeTranslationRepository(), FakeTranslator(change))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        runCurrent()
        viewModel.onEvent(RecipeDetailEvent.Translate(RecipeLanguage.CATALAN))
        runCurrent()
        return viewModel
    }

    @Test
    fun `detail state exposes valid cached languages for picker indicators`() = runTest {
        val translations = FakeTranslationRepository(available = setOf("ca", "es"))
        val viewModel = detailViewModel(
            recipeRepository = FakeRecipeRepository(sourceRecipe()),
            translations = translations,
            ai = FakeTranslator(),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        runCurrent()

        assertEquals(
            setOf(RecipeLanguage.CATALAN, RecipeLanguage.SPANISH),
            viewModel.uiState.value.translatedLanguages,
        )
    }

    private fun detailViewModel(
        recipeRepository: FakeRecipeRepository,
        translations: FakeTranslationRepository,
        ai: FakeTranslator,
    ): RecipeDetailViewModel {
        val clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)
        return RecipeDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("recipeId" to RECIPE_ID)),
            recipeRepository = recipeRepository,
            cookHistoryRepository = FakeCookHistoryRepository(),
            cookingTimerRepository = FakeCookingTimerRepository(),
            folderRepository = FakeFolderRepository(),
            tagRepository = FakeTagRepository(),
            imageStore = FakeImageStore(),
            translateRecipe = TranslateRecipe(ai, translations, clock),
            translationRepository = translations,
            transferRepository = FakeTransferRepository(),
            clock = clock,
        )
    }

    private class FakeFolderRepository : FolderRepository {
        override fun observeAll(): Flow<List<Folder>> = kotlinx.coroutines.flow.flowOf(emptyList())
        override fun observeAllWithCounts(): Flow<List<FolderSummary>> = kotlinx.coroutines.flow.flowOf(emptyList())
        override suspend fun create(name: String, color: FolderColor, icon: FolderIcon): Folder =
            Folder(id = "f1", name = name, color = color, icon = icon)
        override suspend fun update(id: String, name: String, color: FolderColor, icon: FolderIcon) = true
        override suspend fun delete(id: String) = Unit
    }

    private class FakeTagRepository : TagRepository {
        override fun observeAll(): Flow<List<Tag>> = kotlinx.coroutines.flow.flowOf(emptyList())
        override suspend fun findOrCreate(names: List<String>): List<Tag> =
            names.map { Tag(it.lowercase(), it) }
        override fun observeAllWithCounts(): Flow<List<cat.receptari.app.domain.model.TagSummary>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
        override suspend fun rename(id: String, newName: String) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private fun sourceRecipe(): Recipe = Recipe(
        id = RECIPE_ID,
        title = "Olive oil toast",
        originalLanguage = "en",
        createdAt = Instant.EPOCH,
        updatedAt = Instant.EPOCH,
    )

    private class FakeTranslationRepository(
        private val available: Set<String> = emptySet(),
    ) : RecipeTranslationRepository {
        override suspend fun get(
            recipeId: String,
            language: String,
        ): RecipeTranslationVariant? = null

        override suspend fun getAll(
            recipeId: String,
            sourceFingerprint: String,
        ): List<RecipeTranslationVariant> = emptyList()

        override suspend fun save(variant: RecipeTranslationVariant) = Unit

        override suspend fun getAvailableLanguages(
            recipeId: String,
            sourceFingerprint: String,
        ): Set<String> = available
    }

    private class FakeTranslator(
        private val whileTranslating: suspend () -> Unit = {},
    ) : RecipeTranslator {
        override suspend fun translate(request: TranslationRequest): Result<TranslationResult> {
            whileTranslating()
            return Result.success(
                TranslationResult(
                    title = "Pa amb oli",
                    sourceLanguage = "en",
                    ingredientSections = emptyList(),
                    ingredients = emptyList(),
                    instructionSections = emptyList(),
                    steps = emptyList(),
                ),
            )
        }

        override suspend fun testKey(): Result<Unit> = Result.success(Unit)

    }

    private class FakeRecipeRepository(initial: Recipe) : RecipeRepository {
        private val recipe = MutableStateFlow<Recipe?>(initial)
        var saved: Recipe? = null

        override fun observeRecipe(id: String): Flow<Recipe?> = recipe
        override suspend fun getRecipe(id: String): Recipe? = recipe.value
        override suspend fun getAllRecipes(): List<Recipe> = listOfNotNull(recipe.value)
        override suspend fun save(recipe: Recipe) {
            saved = recipe
            this.recipe.value = recipe
        }
        override fun observeSummaries(query: RecipeQuery): Flow<List<RecipeSummary>> = flowOf(emptyList())
        override suspend fun update(id: String, transform: (Recipe) -> Recipe): Boolean {
            save(transform(getRecipe(id) ?: return false))
            return true
        }

        override suspend fun delete(id: String) = Unit
        override suspend fun setFavorite(id: String, isFavorite: Boolean) = Unit
    }

    private class FakeTransferRepository : RecipeTransferRepository {
        override suspend fun createTransfer(recipeIds: Set<String>?): Result<RecipeTransferArchive> =
            Result.failure(UnsupportedOperationException())

        override suspend fun importTransfer(
            packageFile: java.io.File,
        ): Result<RecipeTransferResult> = Result.failure(UnsupportedOperationException())
    }

    private class FakeCookHistoryRepository : CookHistoryRepository {
        override fun observeEvents(recipeId: String): Flow<List<CookEvent>> = flowOf(emptyList())
        override suspend fun markCooked(recipeId: String, cookedAt: Instant?, note: String?) = "event"
        override suspend fun deleteEvent(id: String) = Unit
    }

    private class FakeCookingTimerRepository : CookingTimerRepository {
        override fun observeTimers(): Flow<List<CookingTimer>> = flowOf(emptyList())
        override fun canScheduleExactAlarms(): Boolean = true
        override suspend fun start(recipeId: String, stepId: String?, label: String, durationSeconds: Long) = Unit
        override suspend fun pause(timerId: String) = Unit
        override suspend fun resume(timerId: String) = Unit
        override suspend fun addTime(timerId: String, seconds: Long) = Unit
        override suspend fun cancel(timerId: String) = Unit
        override suspend fun cancelForRecipe(recipeId: String) = Unit
        override suspend fun complete(timerId: String) = Unit
        override suspend fun refreshNotifications() = Unit
        override suspend fun restoreAfterBoot() = Unit
    }

    private class FakeImageStore : ImageStore {
        override suspend fun save(recipeId: String, bytes: ByteArray): String = error("unused")
        override suspend fun delete(relativePath: String) = Unit
        override fun absolutePathOf(relativePath: String): String = relativePath
    }

    private companion object {
        const val RECIPE_ID = "recipe"
    }
}
