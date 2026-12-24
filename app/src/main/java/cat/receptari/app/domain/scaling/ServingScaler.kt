package cat.receptari.app.domain.scaling

import cat.receptari.app.domain.model.Ingredient
import cat.receptari.app.domain.model.IngredientSection
import cat.receptari.app.domain.parser.IngredientParser
import kotlin.math.abs

/**
 * Scales ingredient quantities for a chosen number of servings.
 *
 * Pure, display-time only. Nothing here reads or writes storage: the stored base recipe
 * must be unchanged by the multiplier (PRD §3.3, §14), so the output is always a
 * [ScaledIngredient] and never an [Ingredient].
 */
object ServingScaler {

    private const val EPSILON = 1e-9

    /**
     * The multiplier to apply, or null when scaling is not meaningful — the recipe has no
     * base serving count, or either count is zero or negative. A null factor means the UI
     * should not offer the multiplier at all.
     */
    fun factor(baseServings: Int?, targetServings: Int): Double? {
        if (baseServings == null || baseServings <= 0) return null
        if (targetServings <= 0) return null
        return targetServings.toDouble() / baseServings
    }

    fun scale(ingredient: Ingredient, factor: Double?): ScaledIngredient {
        val applies = factor != null && abs(factor - 1.0) > EPSILON && ingredient.quantity != null

        // The number that gets replaced on screen is the one in the text, so that is the one to
        // multiply. The stored copy may predate a parser fix: "1½" used to be saved as 1.
        val written = if (applies) {
            IngredientParser.leadingMeasurement(ingredient.displayText ?: ingredient.originalText)
        } else {
            null
        }
        val quantity = written?.quantity ?: ingredient.quantity
        val quantityMax = if (written != null) written.quantityMax else ingredient.quantityMax

        return ScaledIngredient(
            id = ingredient.id,
            // An ingredient with no numeric quantity — "sal al gust", "un grapat de julivert"
            // — passes through completely untouched (PRD §3.3).
            quantity = if (applies) quantity!! * factor!! else quantity,
            quantityMax = if (applies) quantityMax?.times(factor!!) else quantityMax,
            unit = ingredient.unit,
            name = ingredient.name,
            note = ingredient.note,
            originalText = ingredient.originalText,
            displayText = ingredient.displayText,
            wasScaled = applies,
        )
    }

    fun scaleSection(section: IngredientSection, factor: Double?): ScaledIngredientSection =
        ScaledIngredientSection(
            id = section.id,
            name = section.name,
            ingredients = section.ingredients.map { scale(it, factor) },
        )

    fun scaleSections(
        sections: List<IngredientSection>,
        factor: Double?,
    ): List<ScaledIngredientSection> = sections.map { scaleSection(it, factor) }
}
