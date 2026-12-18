package es.ishigooka.iforgor.backup

import android.content.Context
import android.net.Uri
import es.ishigooka.iforgor.data.BackupError
import es.ishigooka.iforgor.data.BackupException
import es.ishigooka.iforgor.data.BackupLimits
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** The document read/write seam; the app implementation is backed by SAF URIs. */
interface BackupFiles {
    fun read(uri: Uri): String

    fun write(
        uri: Uri,
        text: String,
    )
}

/**
 * Reads and writes backup text through `ContentResolver` document URIs.
 *
 * A read is byte-bounded and decoded as strict UTF-8, so a huge or binary file
 * cannot turn into replacement characters and pass as JSON. No storage
 * permission is requested: the caller only receives URIs from SAF.
 */
class ContentResolverBackupFiles(
    context: Context,
) : BackupFiles {
    private val resolver = context.applicationContext.contentResolver

    override fun read(uri: Uri): String =
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("No document stream")
            input.use { readUtf8Bounded(it, BackupLimits.MAX_FILE_BYTES) }
        } catch (error: BackupException) {
            throw error
        } catch (error: IOException) {
            throw BackupException(BackupError.UNREADABLE, error)
        } catch (error: SecurityException) {
            throw BackupException(BackupError.UNREADABLE, error)
        }

    override fun write(
        uri: Uri,
        text: String,
    ) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > BackupLimits.MAX_FILE_BYTES) {
            throw BackupException(BackupError.TOO_LARGE)
        }
        try {
            val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("No document stream")
            output.use { it.write(bytes) }
        } catch (error: IOException) {
            throw BackupException(BackupError.UNREADABLE, error)
        } catch (error: SecurityException) {
            throw BackupException(BackupError.UNREADABLE, error)
        }
    }
}

/** Reads at most [maxBytes] as strict UTF-8; rejects more or malformed bytes. */
internal fun readUtf8Bounded(
    input: InputStream,
    maxBytes: Int,
): String {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (bytes.size() + read > maxBytes) {
            throw BackupException(BackupError.TOO_LARGE)
        }
        bytes.write(buffer, 0, read)
    }
    val decoder =
        Charsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
        decoder.decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    } catch (error: CharacterCodingException) {
        throw BackupException(BackupError.INVALID_FORMAT, error)
    }
}
