package cat.receptari.app.ui.importer

/** What another app shared into Receptari, and so which import it belongs in. */
sealed interface SharedImport {
    data class Website(val url: String) : SharedImport
    data class Text(val text: String) : SharedImport
}

/**
 * Browsers and messaging apps share a link with a line about it, so a link with little around
 * it means the page. A long text with a link in it is the recipe itself.
 */
internal fun sharedImport(text: String): SharedImport? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    val url = LINK.find(trimmed)?.value?.trimEnd('.', ',', ';', ')', '"', '»', '”')
    return if (url != null && trimmed.length - url.length <= MAX_CAPTION_CHARS) {
        SharedImport.Website(url)
    } else {
        SharedImport.Text(trimmed)
    }
}

private val LINK = Regex("https?://\\S+", RegexOption.IGNORE_CASE)

/** A title and a comment. The shortest real recipe is longer than this. */
private const val MAX_CAPTION_CHARS = 200
