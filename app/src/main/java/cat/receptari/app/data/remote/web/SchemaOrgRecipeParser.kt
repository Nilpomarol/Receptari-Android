package cat.receptari.app.data.remote.web

import cat.receptari.app.domain.ai.DraftRecipe
import cat.receptari.app.domain.ai.DraftSection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Duration

/**
 * Reads a schema.org `Recipe` out of a page, from JSON-LD first and microdata second.
 *
 * Written defensively on purpose: this parses documents from the open web, where every
 * optional field is optional in a different way. `recipeInstructions` alone appears as a
 * string, an array of strings, an array of `HowToStep` objects, an array of `HowToSection`
 * objects containing `HowToStep`s, or any of them mixed — all of which occur in the wild. Anything
 * unrecognised yields null and the caller falls back to the model rather than guessing.
 */
internal object SchemaOrgRecipeParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(document: Document): DraftRecipe? =
        findJsonLdRecipe(document)?.toDraft() ?: parseMicrodata(document)

    /** The recipe's own photo, or the one the page offers for link previews. May be relative. */
    fun imageUrl(document: Document): String? =
        findJsonLdRecipe(document)?.get("image").imageUrl()
            ?: document.selectFirst("meta[property=og:image]")?.attr("content")
                ?.takeIf { it.isNotBlank() }

    // ---------------------------------------------------------------- JSON-LD

    private fun findJsonLdRecipe(document: Document): JsonObject? =
        document.select("script[type=application/ld+json]")
            .asSequence()
            .mapNotNull { script -> runCatching { json.parseToJsonElement(script.data()) }.getOrNull() }
            .flatMap { it.flattenGraph() }
            .firstOrNull { it.hasType("Recipe") }

    /**
     * JSON-LD arrives as a single object, an array of objects, an object wrapping an `@graph`
     * array, or a page whose `mainEntity` is the recipe. Flattening them all means the search
     * above only handles one shape.
     */
    private fun JsonElement.flattenGraph(): Sequence<JsonObject> = when (this) {
        is JsonArray -> asSequence().flatMap { it.flattenGraph() }
        is JsonObject -> sequenceOf(this) +
            listOfNotNull(this["@graph"], this["mainEntity"]).asSequence().flatMap { it.flattenGraph() }
        else -> emptySequence()
    }

    /** `@type` is a string on most sites and an array on some. */
    private fun JsonObject.hasType(name: String): Boolean =
        this["@type"]?.asStringList().orEmpty().any { it.equals(name, ignoreCase = true) }

    /** `image` is a URL, an `ImageObject`, or an array of either. */
    private fun JsonElement?.imageUrl(): String? = when (this) {
        null -> null
        is JsonPrimitive -> contentOrNullIfBlank()
        is JsonObject -> (this["url"] ?: this["contentUrl"]).imageUrl()
        is JsonArray -> firstNotNullOfOrNull { it.imageUrl() }
    }

    private fun JsonObject.toDraft(): DraftRecipe {
        val ingredients = (this["recipeIngredient"] ?: this["ingredients"])?.asStringList().orEmpty()
        val steps = this["recipeInstructions"].toInstructionSections()

        return DraftRecipe(
            title = this["name"]?.asText(),
            prepTimeMinutes = this["prepTime"]?.asText()?.isoDurationMinutes(),
            cookTimeMinutes = this["cookTime"]?.asText()?.isoDurationMinutes(),
            totalTimeMinutes = this["totalTime"]?.asText()?.isoDurationMinutes(),
            servings = this["recipeYield"]?.asStringList()?.firstNotNullOfOrNull { it.leadingInt() },
            originalLanguage = this["inLanguage"]?.asText()?.takeIf { LANGUAGE_TAG.matches(it) },
            sourceName = this["author"].authorName(),
            notes = this["description"]?.asText(),
            ingredientSections = ingredients.toSectionOrEmpty(),
            instructionSections = steps,
        )
    }

    /** `author` is a string, an object with `name`, or an array of either. */
    private fun JsonElement?.authorName(): String? = when (this) {
        null -> null
        is JsonPrimitive -> contentOrNullIfBlank()
        is JsonObject -> this["name"]?.asText()
        is JsonArray -> firstOrNull().authorName()
    }

    /**
     * Sections keep the source's own grouping; steps outside any section become an unnamed one,
     * in the place where they appeared.
     */
    private fun JsonElement?.toInstructionSections(): List<DraftSection> {
        val sections = mutableListOf<DraftSection>()
        var loose = emptyList<String>()

        fun closeLoose() {
            sections += loose.toSectionOrEmpty()
            loose = emptyList()
        }

        fun visit(element: JsonElement?) {
            when {
                element is JsonArray -> element.forEach { visit(it) }

                element is JsonObject && element.hasType("ItemList") ->
                    visit(element["itemListElement"])

                element is JsonObject && element.hasType("HowToSection") -> {
                    val lines = element.toStepLines()
                    // With nothing inside, the name is all there is and is already the line.
                    val isNamed = "itemListElement" in element || "text" in element
                    if (isNamed && lines.isNotEmpty()) {
                        closeLoose()
                        sections += DraftSection(name = element["name"]?.asText(), lines = lines)
                    } else {
                        loose = loose + lines
                    }
                }

                else -> loose = loose + element.toStepLines()
            }
        }

        visit(this)
        closeLoose()
        return sections
    }

    /** Flattens `HowToStep` objects, plain strings, and nested lists into step text. */
    private fun JsonElement?.toStepLines(): List<String> = when (this) {
        null, JsonNull -> emptyList()
        is JsonPrimitive -> content.htmlToLines()
        is JsonArray -> flatMap { it.toStepLines() }
        // The name of a step is a heading for its text, so it only counts when it is alone.
        is JsonObject -> listOf("text", "itemListElement", "item", "name")
            .firstNotNullOfOrNull { key -> this[key].toStepLines().takeIf { it.isNotEmpty() } }
            .orEmpty()
    }

    // -------------------------------------------------------------- Microdata

    private fun parseMicrodata(document: Document): DraftRecipe? {
        val scope = document.selectFirst("[itemtype~=(?i)schema\\.org/Recipe]") ?: return null

        val ingredients = scope.prop("recipeIngredient", "ingredients").map { it.text() }
        val steps = scope.prop("recipeInstructions").flatMap { it.textLines() }
        if (ingredients.isEmpty() && steps.isEmpty()) return null

        return DraftRecipe(
            title = scope.prop("name").firstOrNull()?.text()?.takeIf { it.isNotBlank() },
            prepTimeMinutes = scope.propContent("prepTime")?.isoDurationMinutes(),
            cookTimeMinutes = scope.propContent("cookTime")?.isoDurationMinutes(),
            totalTimeMinutes = scope.propContent("totalTime")?.isoDurationMinutes(),
            servings = scope.prop("recipeYield").firstOrNull()?.text()?.leadingInt(),
            sourceName = scope.prop("author").firstOrNull()?.text()?.takeIf { it.isNotBlank() },
            ingredientSections = ingredients.toSectionOrEmpty(),
            instructionSections = steps.toSectionOrEmpty(),
        )
    }

    private fun Element.prop(vararg names: String): List<Element> =
        names.flatMap { name -> select("[itemprop=$name]") }

    /** Times are usually on a `<time datetime="PT20M">`, so the attribute beats the text. */
    private fun Element.propContent(name: String): String? =
        selectFirst("[itemprop=$name]")?.let { element ->
            element.attr("datetime").takeIf { it.isNotBlank() }
                ?: element.attr("content").takeIf { it.isNotBlank() }
                ?: element.text().takeIf { it.isNotBlank() }
        }

    // ---------------------------------------------------------------- Helpers

    private fun JsonElement.asStringList(): List<String> = when (this) {
        is JsonPrimitive -> listOfNotNull(contentOrNullIfBlank())
        is JsonArray -> flatMap { it.asStringList() }
        is JsonObject -> listOfNotNull(this["name"]?.asText())
    }

    private fun JsonElement.asText(): String? =
        (this as? JsonPrimitive)?.contentOrNullIfBlank()
            ?: (this as? JsonObject)?.get("name")?.let { (it as? JsonPrimitive)?.contentOrNullIfBlank() }

    private fun JsonPrimitive.contentOrNullIfBlank(): String? =
        content.takeIf { it.isNotBlank() && it != "null" }?.stripHtml()

    /**
     * schema.org durations are ISO 8601 (`PT1H30M`). Some sites write plain minutes instead,
     * so that is accepted too rather than silently losing the time. Others spell out empty
     * years and months (`P0Y0M0DT0H35M0.000S`), which [Duration] does not read.
     */
    private fun String.isoDurationMinutes(): Int? {
        val trimmed = trim()
        val fromIso = runCatching { Duration.parse(trimmed.replace(EMPTY_YEARS_AND_MONTHS, "P")) }
            .getOrNull()
            ?.toMinutes()
            ?.toInt()
        return (fromIso ?: trimmed.toIntOrNull())?.takeIf { it > 0 }
    }

    private val EMPTY_YEARS_AND_MONTHS = Regex("^P(?:0+Y)?(?:0+M)?")

    /** `ca`, `es-ES`. Some sites put the language's name there instead. */
    private val LANGUAGE_TAG = Regex("[A-Za-z]{2,3}(?:[-_].*)?")

    private fun String.leadingInt(): Int? =
        Regex("\\d+").find(this)?.value?.toIntOrNull()?.takeIf { it > 0 }

    /** Fields routinely contain markup, or entities such as `&amp;` and `&frac12;`. */
    private fun String.stripHtml(): String =
        if (contains('<') || contains('&')) Jsoup.parseBodyFragment(this).text().trim() else trim()

    private fun List<String>.toSectionOrEmpty(): List<DraftSection> =
        filter { it.isNotBlank() }
            .let { lines -> if (lines.isEmpty()) emptyList() else listOf(DraftSection(lines = lines)) }
}
