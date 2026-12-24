package cat.receptari.app.data.remote.web

import cat.receptari.app.core.util.IoDispatcher
import cat.receptari.app.domain.importer.ImportError
import cat.receptari.app.domain.importer.WebPage
import cat.receptari.app.domain.importer.WebPageSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OkHttpWebPageSource @Inject constructor(
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : WebPageSource {

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun load(url: String): Result<WebPage> = runInterruptible(ioDispatcher) {
        val normalized = normalize(url) ?: return@runInterruptible Result.failure(ImportError.InvalidUrl)

        try {
            fetch(normalized).use { response ->
                if (!response.isSuccessful) {
                    return@runInterruptible Result.failure(ImportError.PageUnreachable)
                }
                // peekBody reads at most MAX_HTML_BYTES, so a huge or endless response cannot
                // exhaust memory before the text cap below ever applies.
                val html = response.peekBody(MAX_HTML_BYTES).string()

                Result.success(parseWebPage(html, normalized))
            }
        } catch (e: UnknownHostException) {
            Result.failure(ImportError.Offline)
        } catch (e: IOException) {
            Result.failure(ImportError.PageUnreachable)
        } catch (e: IllegalArgumentException) {
            Result.failure(ImportError.InvalidUrl)
        }
    }

    override suspend fun loadImage(url: String): ByteArray? = runInterruptible(ioDispatcher) {
        try {
            fetch(url).use { response ->
                val isImage = response.header("Content-Type").orEmpty().startsWith("image/")
                if (!response.isSuccessful || !isImage) return@use null
                // One byte over the cap means there was more, and half a photo is no use.
                response.peekBody(MAX_IMAGE_BYTES + 1).bytes()
                    .takeIf { it.size in 1..MAX_IMAGE_BYTES }
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** Blocking. Callers run it interruptibly, so closing the import sheet stops the download. */
    private fun fetch(url: String): Response {
        val request = Request.Builder()
            .url(url)
            // Some recipe sites serve a stripped page to unknown clients, which loses
            // exactly the JSON-LD block worth having.
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "ca,es;q=0.9,en;q=0.8")
            .build()
        return client.newCall(request).execute()
    }

    /** Accepts what a person would paste: bare hosts get `https://`, and only http(s) is allowed. */
    private fun normalize(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val withScheme = when {
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.contains("://") -> return null
            else -> "https://$trimmed"
        }
        return withScheme.takeIf { it.contains('.') }
    }

    private companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

        /** Real recipe pages are well under this, inline JSON-LD included. */
        const val MAX_HTML_BYTES = 5L * 1024 * 1024

        const val MAX_IMAGE_BYTES = 15L * 1024 * 1024
    }
}

/** Enough for any recipe page; caps what a hostile or enormous page can cost. */
private const val MAX_TEXT_CHARS = 60_000

internal fun parseWebPage(html: String, url: String): WebPage {
    val document = Jsoup.parse(html, url)
    val structured = SchemaOrgRecipeParser.parse(document)
    // Android refuses plain http, and an image host that still lists it serves https as well.
    val imageUrl = SchemaOrgRecipeParser.imageUrl(document)
        ?.let { url.toHttpUrlOrNull()?.resolve(it) }
        ?.newBuilder()?.scheme("https")?.build()?.toString()
    val language = document.selectFirst("html")?.attr("lang")?.takeIf { it.isNotBlank() }

    // Scripts and styles are text too, and would otherwise dominate the payload sent to the
    // model. A header holding the h1 is the recipe's, not the site's.
    document.select("script, style, noscript, nav, header:not(:has(h1)), footer").remove()

    return WebPage(
        url = url,
        structured = structured,
        text = document.body().textLines().joinToString("\n").take(MAX_TEXT_CHARS),
        language = language,
        imageUrl = imageUrl,
    )
}
