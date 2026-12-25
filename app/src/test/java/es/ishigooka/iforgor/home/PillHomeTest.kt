package es.ishigooka.iforgor.home

import android.net.Uri
import es.ishigooka.iforgor.alarm.DoseActionController
import es.ishigooka.iforgor.alarm.DoseActionRunner
import es.ishigooka.iforgor.alarm.DoseActionRuntime
import es.ishigooka.iforgor.alarm.PillEdit
import es.ishigooka.iforgor.alarm.PillWriteController
import es.ishigooka.iforgor.alarm.ScheduleWriter
import es.ishigooka.iforgor.alarm.SettingsOutcome
import es.ishigooka.iforgor.alarm.SettingsUpdater
import es.ishigooka.iforgor.alarm.SettingsWriteController
import es.ishigooka.iforgor.alarm.SnoozeOutcome
import es.ishigooka.iforgor.alarm.WriteOutcome
import es.ishigooka.iforgor.backup.BackupController
import es.ishigooka.iforgor.backup.BackupFile
import es.ishigooka.iforgor.backup.BackupFiles
import es.ishigooka.iforgor.backup.BackupImportOutcome
import es.ishigooka.iforgor.backup.BackupImporter
import es.ishigooka.iforgor.data.BackupDatabase
import es.ishigooka.iforgor.data.BackupRead
import es.ishigooka.iforgor.data.BackupStore
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.read.DayRange
import es.ishigooka.iforgor.read.HomeReads
import es.ishigooka.iforgor.read.Snapshot
import es.ishigooka.iforgor.read.SnapshotReadState
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class PillHomeTest {
    private class FakeReads : HomeReads {
        override val snapshot = MutableStateFlow(Snapshot())
        override val readState = MutableStateFlow(SnapshotReadState.Loaded)
        override val generation = MutableStateFlow(0L)

        override fun retry(): Job = Job()

        override suspend fun dayRange(
            from: LocalDate,
            to: LocalDate,
        ): DayRange = DayRange(emptyList(), emptyList(), emptyList())
    }

    private class FakeWriter(
        private val gate: CompletableDeferred<Unit>? = null,
    ) : ScheduleWriter {
        override suspend fun savePill(edit: PillEdit): WriteOutcome {
            gate?.await()
            return WriteOutcome.Saved(edit.pillId)
        }

        override suspend fun deletePill(
            pillId: Long,
            deleteHistory: Boolean,
        ): WriteOutcome {
            gate?.await()
            return WriteOutcome.Saved(pillId)
        }
    }

    private class FakeStore : BackupStore {
        override suspend fun readBackup(): BackupRead = BackupRead(BackupDatabase())

        override suspend fun replaceBackup(database: BackupDatabase) = Unit
    }

    private class FakeFiles : BackupFiles {
        override fun read(uri: Uri): BackupFile = error("unused")

        override fun write(
            uri: Uri,
            text: String,
        ) = error("unused")
    }

    private object FakeDoseRuntime : DoseActionRuntime {
        override suspend fun onAction(
            action: UserAction,
            doseIds: LongArray,
        ): Int = 0

        override suspend fun onSnooze(doseIds: LongArray): SnoozeOutcome = SnoozeOutcome(emptyList())

        override suspend fun onScheduledAction(
            action: UserAction,
            ruleId: Long,
            scheduledAt: Instant,
        ): Int = 0
    }

    private class Fixture(
        val home: PillHome,
        val pillWrites: PillWriteController,
        val settingsWrites: SettingsWriteController,
    )

    private fun fixture(gate: CompletableDeferred<Unit>? = null): Fixture {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val pillWrites = PillWriteController(FakeWriter(gate), scope)
        val settingsWrites =
            SettingsWriteController(
                SettingsUpdater {
                    gate?.await()
                    SettingsOutcome.Saved
                },
                scope,
            )
        val backup =
            BackupController(
                store = FakeStore(),
                currentSettings = { AlarmSettings() },
                importer = BackupImporter { BackupImportOutcome.Imported },
                files = FakeFiles(),
                scope = scope,
            )
        val home =
            PillHome(
                reads = FakeReads(),
                settings = MutableStateFlow(AlarmSettings()),
                time = AppTime.Default,
                pillWrites = pillWrites,
                settingsWrites = settingsWrites,
                doseActions = DoseActionController(FakeDoseRuntime, DoseActionRunner(scope)),
                backup = backup,
            )
        return Fixture(home, pillWrites, settingsWrites)
    }

    @Test
    fun `navigation moves between routes and back`() {
        val home = fixture().home

        assertEquals(HomeRoute.List, home.route.value)

        home.openNewPill()
        assertEquals(HomeRoute.NewPill, home.route.value)
        home.back()
        assertEquals(HomeRoute.List, home.route.value)

        home.openEditPill(42L)
        assertEquals(HomeRoute.EditPill(42L), home.route.value)
        home.back()
        assertEquals(HomeRoute.List, home.route.value)

        home.openSettings()
        assertEquals(HomeRoute.Settings, home.route.value)
        home.openBackup()
        assertEquals(HomeRoute.Backup, home.route.value)
        home.back()
        assertEquals(HomeRoute.Settings, home.route.value)
        home.back()
        assertEquals(HomeRoute.List, home.route.value)
    }

    @Test
    fun `back keeps the editor open while a pill write runs`() =
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            val fixture = fixture(gate)
            fixture.home.openNewPill()

            fixture.pillWrites.save(PillEdit(name = "Aspirin"))
            assertTrue(fixture.pillWrites.state.value.running)

            fixture.home.back()
            assertEquals(HomeRoute.NewPill, fixture.home.route.value)

            gate.complete(Unit)
            withTimeout(2_000) { fixture.pillWrites.state.first { !it.running } }

            fixture.home.back()
            assertEquals(HomeRoute.List, fixture.home.route.value)
        }

    @Test
    fun `back keeps settings open while a settings write runs`() =
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            val fixture = fixture(gate)
            fixture.home.openSettings()

            fixture.settingsWrites.save(AlarmSettings())
            assertTrue(fixture.settingsWrites.state.value.running)

            fixture.home.back()
            assertEquals(HomeRoute.Settings, fixture.home.route.value)

            gate.complete(Unit)
            withTimeout(2_000) { fixture.settingsWrites.state.first { !it.running } }

            fixture.home.back()
            assertEquals(HomeRoute.List, fixture.home.route.value)
        }
}
