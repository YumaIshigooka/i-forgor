package es.ishigooka.iforgor.backup

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.alarm.AlarmRuntime
import es.ishigooka.iforgor.alarm.AlarmScheduler
import es.ishigooka.iforgor.alarm.NotificationCenter
import es.ishigooka.iforgor.alarm.RingSession
import es.ishigooka.iforgor.data.BackupCodec
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.data.SettingsStore
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.testReadScope
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class BackupFlowTest {
    private class FakeFiles : BackupFiles {
        var readFile: BackupFile = BackupFile("chosen.json", "")
        var written: String? = null

        override fun read(uri: Uri): BackupFile = readFile

        override fun write(
            uri: Uri,
            text: String,
        ) {
            written = text
        }
    }

    private lateinit var context: Context
    private lateinit var db: Db
    private lateinit var repository: PillsRepository
    private lateinit var settings: SettingsStore
    private lateinit var runtime: AlarmRuntime
    private lateinit var files: FakeFiles
    private lateinit var controller: BackupController
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-07T07:00:00Z")
    private val clock: Clock = Clock.fixed(now, zone)
    private val time: AppTime = AppTime.fixed(clock, zone)
    private val uri: Uri = Uri.parse("content://test/backup")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteSharedPreferences("alarm_settings")
        db = Db(context, name = null)
        repository = PillsRepository(db, time, readScope = testReadScope())
        settings = SettingsStore(context)
        files = FakeFiles()
        runtime =
            AlarmRuntime(
                context = context,
                repository = repository,
                settings = settings,
                scheduler = AlarmScheduler(context, time),
                notifications = NotificationCenter(context),
                ringSession = RingSession(),
                time = time,
            )
        controller =
            BackupController(
                store = repository,
                currentSettings = { settings.settings.value },
                importer = runtime,
                files = files,
                scope = CoroutineScope(Dispatchers.Unconfined),
            )
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteSharedPreferences("alarm_settings")
    }

    private suspend fun awaitState(
        states: StateFlow<BackupState>,
        predicate: (BackupState) -> Boolean,
    ): BackupState =
        withTimeout(5_000) {
            states.first(predicate)
        }

    @Test
    fun `P46 controller runtime repository round-trip with only file IO faked`() =
        runBlocking {
            val custom = AlarmSettings(graceMinutes = 5, defaultSnoozeMinutes = 15)
            settings.update(custom)
            val pillId =
                repository.savePill(
                    Pill(name = "Aspirin"),
                    listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))),
                )

            controller.exportTo(uri)
            val exported = awaitState(controller.state) { it is BackupState.Exported }
            assertEquals(BackupState.Exported(skippedRows = 0), exported)
            val text = requireNotNull(files.written)
            val decoded = BackupCodec.decode(text)
            assertEquals(custom, decoded.settings)
            assertEquals(
                "Aspirin",
                decoded.database.pills
                    .single()
                    .pill.name,
            )

            repository.deletePill(pillId)
            settings.update(AlarmSettings())
            files.readFile = BackupFile("before-device.json", text)

            controller.prepareImport(uri)
            val prepared = awaitState(controller.state) { it is BackupState.NeedsConfirmation }
            assertEquals(
                "before-device.json",
                (prepared as BackupState.NeedsConfirmation).sourceName,
            )

            controller.confirmImport()
            val imported =
                awaitState(controller.state) {
                    it is BackupState.Imported ||
                        it is BackupState.ImportFailed ||
                        it is BackupState.ImportedNotArmed
                }

            assertEquals(BackupState.Imported, imported)
            assertEquals(custom, settings.settings.value)
            repository.refresh()
            assertTrue(repository.current().pills.any { it.name == "Aspirin" })
        }
}
