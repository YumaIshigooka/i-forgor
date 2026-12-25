package es.ishigooka.iforgor.backup

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import es.ishigooka.iforgor.data.BackupException
import es.ishigooka.iforgor.data.BackupLimits
import es.ishigooka.iforgor.domain.BackupError
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** A picked document: its SAF display name (when available) and its UTF-8 text. */
data class BackupFile(
    val name: String?,
    val text: String,
)

/** The document read/write seam; the app implementation is backed by SAF URIs. */
interface BackupFiles {
    fun read(uri: Uri): BackupFile

    fun write(
        uri: Uri,
        text: String,
    )
}

/**
 * Reads and writes backup text through `ContentResolver` document URIs.
 *
 * This seam owns the document contract: the byte cap in both directions, strict
 * UTF-8 on read, the SAF display name, and direction-specific failure names. A
 * huge or binary file cannot turn into replacement characters and pass as JSON.
 * No storage permission is requested: the caller only receives URIs from SAF.
 */
class ContentResolverBackupFiles(
    context: Context,
) : BackupFiles {
    private val resolver = context.applicationContext.contentResolver

    override fun read(uri: Uri): BackupFile =
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("No document stream")
            val text = input.use { readUtf8Bounded(it, BackupLimits.MAX_FILE_BYTES) }
            BackupFile(name = displayName(uri), text = text)
        } catch (error: BackupException) {
            throw error
        } catch (error: IOException) {
            throw BackupException(BackupError.READ_FAILED, error)
        } catch (error: SecurityException) {
            throw BackupException(BackupError.READ_FAILED, error)
        }

    override fun write(
        uri: Uri,
        text: String,
    ) {
        val bytes = utf8BytesBounded(text, BackupLimits.MAX_FILE_BYTES)
        try {
            val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("No document stream")
            output.use { it.write(bytes) }
        } catch (error: IOException) {
            throw BackupException(BackupError.WRITE_FAILED, error)
        } catch (error: SecurityException) {
            throw BackupException(BackupError.WRITE_FAILED, error)
        }
    }

    private fun displayName(uri: Uri): String? =
        try {
            resolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                ?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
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

/** Encodes strict UTF-8 and rejects text above [maxBytes] before writing it. */
internal fun utf8BytesBounded(
    text: String,
    maxBytes: Int,
): ByteArray {
    val bytes = text.toByteArray(Charsets.UTF_8)
    if (bytes.size > maxBytes) throw BackupException(BackupError.TOO_LARGE)
    return bytes
}
