package cat.receptari.app.ui.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedImportTest {

    @Test
    fun `a link with a caption is a page to import`() {
        listOf(
            "https://cuina.example/truita?a=1",
            "Truita de patates\nhttps://cuina.example/truita?a=1",
            "Mira aquesta (https://cuina.example/truita?a=1).",
        ).forEach {
            assertEquals(it, SharedImport.Website("https://cuina.example/truita?a=1"), sharedImport(it))
        }
    }

    @Test
    fun `a recipe that mentions a link is text`() {
        val recipe = "Truita\n" + "4 ous\n".repeat(40) + "https://cuina.example"

        assertEquals(SharedImport.Text(recipe), sharedImport(recipe))
        assertEquals(SharedImport.Text("Truita: 4 ous"), sharedImport(" Truita: 4 ous "))
        assertNull(sharedImport("  "))
    }
}
