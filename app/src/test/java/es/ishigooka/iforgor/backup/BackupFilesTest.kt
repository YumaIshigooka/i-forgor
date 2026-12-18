package es.ishigooka.iforgor.backup

import es.ishigooka.iforgor.data.BackupError
import es.ishigooka.iforgor.data.BackupException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream

class BackupFilesTest {
    @Test
    fun `P40 oversized backup text is rejected before parsing`() {
        val error =
            assertThrows(BackupException::class.java) {
                readUtf8Bounded(ByteArrayInputStream("12345".toByteArray()), maxBytes = 4)
            }

        assertEquals(BackupError.TOO_LARGE, error.error)
    }

    @Test
    fun `P40 text exactly at the size limit is accepted`() {
        val text = "1234"

        assertEquals(text, readUtf8Bounded(ByteArrayInputStream(text.toByteArray()), maxBytes = 4))
    }

    @Test
    fun `P34 invalid UTF-8 is rejected before JSON parsing`() {
        val error =
            assertThrows(BackupException::class.java) {
                readUtf8Bounded(ByteArrayInputStream(byteArrayOf(0xC3.toByte())), maxBytes = 16)
            }

        assertEquals(BackupError.INVALID_FORMAT, error.error)
    }
}
