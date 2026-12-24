package cat.receptari.app.data.remote.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParseWebPageTest {

    private fun page(html: String) = parseWebPage(html, "https://cuina.example/receptes/truita")

    private fun recipe(image: String) =
        """<script type="application/ld+json">{"@type":"Recipe","name":"X","image":$image}</script>"""

    @Test
    fun `a minified page still reads one line per item, and keeps its title`() {
        val html = "<body><header><nav>Inici</nav><h1>Truita</h1></header><ul><li>200 g <b>sucre</b></li>" +
            "<li>4 ous</li></ul><p>Batre.<br>Coure.</p><table><tr><td>1</td><td>ceba</td></tr></table>" +
            "<footer>Avís legal</footer></body>"

        assertEquals("Truita\n200 g sucre\n4 ous\nBatre.\nCoure.\n1 ceba", page(html).text)
    }

    @Test
    fun `line breaks in the source do not split a sentence`() {
        assertEquals("Batre els ous.", page("<header>Logo</header><p>Batre\n   els ous.</p>").text)
    }

    @Test
    fun `finds the photo however the metadata gives it`() {
        val expected = "https://cuina.example/img/a.jpg"
        listOf(
            "\"$expected\"",
            "[\"/img/a.jpg\", \"/img/b.jpg\"]",
            """{"@type":"ImageObject","url":"http://cuina.example/img/a.jpg"}""",
            """[{"@type":"ImageObject","contentUrl":"../img/a.jpg"}]""",
        ).forEach { assertEquals(it, expected, page(recipe(it)).imageUrl) }
    }

    @Test
    fun `falls back to the link preview photo, and to none`() {
        assertEquals(
            "https://cdn.example/a.jpg",
            page("""<meta property="og:image" content="https://cdn.example/a.jpg">""").imageUrl,
        )
        assertNull(page("<p>Hola</p>").imageUrl)
        assertNull(page(recipe("\"data:image/png;base64,AAAA\"")).imageUrl)
    }

    @Test
    fun `reads the language the page declares`() {
        assertEquals("ca-ES", page("""<html lang="ca-ES"><body>Hola</body></html>""").language)
        assertNull(page("<p>Hola</p>").language)
    }
}
