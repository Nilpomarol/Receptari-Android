package cat.receptari.app.data.remote.web

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor

/**
 * The element's text, one entry per line a browser would show.
 *
 * Lines come from the markup, not from the line breaks in the HTML source: a minified page has
 * none, and `<li>200 g sucre</li><li>4 ous</li>` would otherwise read as one ingredient.
 */
internal fun Element.textLines(): List<String> {
    val text = StringBuilder()
    traverse(
        object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                if (node is TextNode) {
                    val isPreformatted = (node.parent() as? Element)?.normalName() == "pre"
                    text.append(if (isPreformatted) node.wholeText else node.text())
                } else {
                    text.append(node.separator())
                }
            }

            override fun tail(node: Node, depth: Int) {
                text.append(node.separator())
            }
        },
    )
    return text.lines()
        .map { it.replace(WHITESPACE, " ").trim() }
        .filter { it.isNotEmpty() }
}

/** The lines of a metadata field, which may be plain text or a fragment of HTML. */
internal fun String.htmlToLines(): List<String> =
    Jsoup.parseBodyFragment(replace("\n", "<br>")).body().textLines()

private fun Node.separator(): String = when {
    this !is Element -> ""
    // The cells of a row are one line: "200 g | sucre".
    normalName() == "td" || normalName() == "th" -> " "
    isBlock || normalName() == "br" -> "\n"
    else -> ""
}

private val WHITESPACE = Regex("[\\s\\u00A0]+")
