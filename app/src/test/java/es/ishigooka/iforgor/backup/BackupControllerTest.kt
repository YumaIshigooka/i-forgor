package es.ishigooka.iforgor.backup

import android.net.Uri
import es.ishigooka.iforgor.data.BackupCodec
import es.ishigooka.iforgor.data.BackupData
import es.ishigooka.iforgor.data.BackupDatabase
import es.ishigooka.iforgor.data.BackupError
import es.ishigooka.iforgor.data.BackupException
import es.ishigooka.iforgor.data.BackupPill
import es.ishigooka.iforgor.data.BackupStore
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class BackupControllerTest {
    private class FakeStore(
        var database: BackupDatabase,
    ) : BackupStore {
        override suspend fun readBackup(): BackupDatabase = database

        override suspend fun replaceBackup(database: BackupDatabase) = error("not used in this test")
    }

    private class FakeImporter(
        private val outcome: BackupImportOutcome = BackupImportOutcome.Imported,
    ) : BackupImporter {
        var calls = 0
        var imported: BackupData? = null

        override suspend fun importBackup(backup: BackupData): BackupImportOutcome {
            calls++
            imported = backup
            return outcome
        }
    }

    private class FakeFiles(
        var text: String = "",
    ) : BackupFiles {
        var written: String? = null
        var readError: Throwable? = null

        override fun read(uri: Uri): String = readError?.let { throw it } ?: text

        override fun write(
            uri: Uri,
            text: String,
        ) {
            written = text
        }
    }

    private val uri: Uri = Uri.parse("content://test/backup")

    private fun sampleBackup(): BackupData {
        val pill = Pill(id = 1, name = "Aspirin")
        val rule = AlarmRule(id = 3, pillId = 1)
        val dose =
            Dose(
                id = 100,
                ruleId = 3,
                pillId = 1,
                localDate = LocalDate.of(2026, 12, 7),
                scheduledAt = Instant.parse("2026-12-07T07:00:00Z"),
                status = DoseStatus.TAKEN,
                actedAt = Instant.parse("2026-12-07T07:01:00Z"),
            )
        return BackupData(
            database =
                BackupDatabase(
                    pills = listOf(BackupPill(pill, Instant.parse("2026-11-01T09:30:00Z"))),
                    rules = listOf(rule),
                    doses = listOf(dose),
                ),
            settings = AlarmSettings(graceMinutes = 5),
        )
    }

    private fun controller(
        store: BackupStore = FakeStore(sampleBackup().database),
        importer: BackupImporter = FakeImporter(),
        files: BackupFiles = FakeFiles(),
        settings: AlarmSettings = sampleBackup().settings,
    ): BackupController =
        BackupController(
            store = store,
            currentSettings = { settings },
            importer = importer,
            files = files,
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

    @Test
    fun `P42 an import is not applied until the user confirms`() {
        val importer = FakeImporter()
        val files = FakeFiles(BackupCodec.encode(sampleBackup()))
        val controller = controller(importer = importer, files = files)

        controller.prepareImport(uri)

        assertTrue(controller.state.value is BackupState.NeedsConfirmation)
        assertEquals(0, importer.calls)
        assertNull(importer.imported)

        controller.confirmImport()

        assertEquals(1, importer.calls)
        assertEquals(sampleBackup(), importer.imported)
        assertEquals(BackupState.Imported, controller.state.value)
    }

    @Test
    fun `P42 cancelling the confirmation leaves local data untouched`() {
        val importer = FakeImporter()
        val files = FakeFiles(BackupCodec.encode(sampleBackup()))
        val controller = controller(importer = importer, files = files)
        controller.prepareImport(uri)

        controller.cancelPreparedImport()

        assertEquals(BackupState.Idle, controller.state.value)
        assertEquals(0, importer.calls)
    }

    @Test
    fun `P33 a newer backup is rejected before confirmation`() {
        val root = JSONObject(BackupCodec.encode(sampleBackup()))
        root.put("version", 2)
        val importer = FakeImporter()
        val files = FakeFiles(root.toString())
        val controller = controller(importer = importer, files = files)

        controller.prepareImport(uri)

        val state = controller.state.value
        assertTrue(state is BackupState.ImportFailed)
        assertEquals(BackupError.NEWER_VERSION, (state as BackupState.ImportFailed).problem)
        assertEquals(0, importer.calls)
    }

    @Test
    fun `P34 a file read failure is reported without touching local data`() {
        val importer = FakeImporter()
        val files = FakeFiles().apply { readError = BackupException(BackupError.UNREADABLE) }
        val controller = controller(importer = importer, files = files)

        controller.prepareImport(uri)

        val state = controller.state.value
        assertTrue(state is BackupState.ImportFailed)
        assertEquals(BackupError.UNREADABLE, (state as BackupState.ImportFailed).problem)
        assertEquals(0, importer.calls)
    }

    @Test
    fun `P38 a failed import outcome is surfaced without a success state`() {
        val cause = IllegalStateException("database")
        val importer = FakeImporter(BackupImportOutcome.Failed(cause))
        val files = FakeFiles(BackupCodec.encode(sampleBackup()))
        val controller = controller(importer = importer, files = files)
        controller.prepareImport(uri)

        controller.confirmImport()

        assertEquals(BackupState.ImportFailed(null, cause), controller.state.value)
    }

    @Test
    fun `P41 an imported-not-armed outcome is not reported as a full success`() {
        val cause = IllegalStateException("alarms")
        val importer = FakeImporter(BackupImportOutcome.ImportedNotArmed(cause))
        val files = FakeFiles(BackupCodec.encode(sampleBackup()))
        val controller = controller(importer = importer, files = files)
        controller.prepareImport(uri)

        controller.confirmImport()

        assertEquals(BackupState.ImportedNotArmed(cause), controller.state.value)
    }

    @Test
    fun `P32 export encodes the full database and settings`() {
        val source = sampleBackup()
        val files = FakeFiles()
        val controller = controller(files = files, settings = source.settings)

        controller.exportTo(uri)

        assertEquals(BackupState.Exported, controller.state.value)
        assertEquals(source, BackupCodec.decode(requireNotNull(files.written)))
    }
}
