package cat.receptari.app.data.image

import android.content.Context
import cat.receptari.app.core.util.IoDispatcher
import cat.receptari.app.domain.repository.ImageStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FileImageStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ImageStore {

    private val imagesDir: File
        get() = File(context.filesDir, DIRECTORY).apply { mkdirs() }

    override suspend fun save(recipeId: String, bytes: ByteArray): String =
        withContext(ioDispatcher) {
            val jpeg = downscaledJpeg(bytes, MAX_EDGE_PX)
            val fileName = "$recipeId-${UUID.randomUUID()}.jpg"
            File(imagesDir, fileName).writeBytes(jpeg)
            "$DIRECTORY/$fileName"
        }

    override suspend fun delete(relativePath: String) {
        withContext(ioDispatcher) {
            File(context.filesDir, relativePath).delete()
        }
    }

    override fun absolutePathOf(relativePath: String): String =
        File(context.filesDir, relativePath).absolutePath

    private companion object {
        const val DIRECTORY = "images"
        const val MAX_EDGE_PX = 1600
    }
}
