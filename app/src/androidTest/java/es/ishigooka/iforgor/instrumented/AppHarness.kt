package es.ishigooka.iforgor.instrumented

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.backup.BackupImportOutcome
import es.ishigooka.iforgor.data.BackupData
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.fail
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.FileInputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Instrumentation helpers for the app under test.
 *
 * The tests run in the app process, so they use the real [IForgorApp] container
 * (database, settings, runtime, controllers) and real Android services. Test
 * Orchestrator runs each case with `clearPackageData`, so a failed case cannot
 * leave controllers, app-scoped work or notifications behind for the next one.
 * Within that fresh process the reset path is the production import path with
 * an empty backup: it replaces every row and setting and cancels the previous
 * alarms, notifications and rings.
 */
internal val targetApp: IForgorApp
    get() = ApplicationProvider.getApplicationContext()

/** Grants `POST_NOTIFICATIONS` where it exists; notifications are always allowed below API 33. */
class GrantNotificationPermissionRule : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS).apply(base, description)
        } else {
            base
        }
}

internal fun resetTargetApp() {
    runBlocking {
        val outcome = targetApp.container.runtime.importBackup(BackupData())
        check(outcome == BackupImportOutcome.Imported) { "empty import reset failed: $outcome" }
    }
    targetApp.container.pillWrites.consume()
    targetApp.container.settingsWrites.consume()
    targetApp.container.doseActions.consume()
    targetApp.container.ringActions.startRing()
    targetApp.container.backup.consume()
}

internal data class SeededPill(
    val pillId: Long,
    val rule: AlarmRule,
)

internal data class SeededDose(
    val pillId: Long,
    val ruleId: Long,
    val dose: Dose,
)

/**
 * Saves a pill with one daily rule. Without [startDate] the rule is bounded
 * like a new rule from the editor: it starts at its first upcoming occurrence.
 */
internal suspend fun seedPill(
    name: String,
    ruleTime: LocalTime,
    active: Boolean = true,
    startDate: LocalDate? = null,
): SeededPill {
    val repository = targetApp.container.repository
    val pillId =
        repository.savePill(
            Pill(name = name, active = active),
            listOf(AlarmRule(defaultTime = ruleTime.truncatedTo(ChronoUnit.MINUTES), startDate = startDate)),
        )
    val rule = repository.current().rules.single { it.pillId == pillId }
    return SeededPill(pillId = pillId, rule = rule)
}

/**
 * Creates a dose at [scheduledAt] for a rule whose default time matches it.
 *
 * The rule starts on the dose's date. A new rule otherwise starts at its first
 * upcoming occurrence, so a past or due dose would lie outside the rule and a
 * policy pass would delete it as stale while it is still `PENDING`.
 */
internal suspend fun seedDose(
    name: String,
    scheduledAt: Instant,
    zone: ZoneId = ZoneId.systemDefault(),
    active: Boolean = true,
): SeededDose {
    val at = scheduledAt.truncatedTo(ChronoUnit.MINUTES)
    val local = at.atZone(zone)
    val seeded =
        seedPill(
            name = name,
            ruleTime = local.toLocalTime(),
            active = active,
            startDate = local.toLocalDate(),
        )
    val dose =
        checkNotNull(targetApp.container.repository.ensureDose(seeded.rule, at, zone)) {
            "the rule disappeared while seeding $name"
        }
    return SeededDose(pillId = seeded.pillId, ruleId = seeded.rule.id, dose = dose)
}

internal fun activeNotifications(): List<StatusBarNotification> =
    targetApp
        .getSystemService(NotificationManager::class.java)
        .activeNotifications
        .toList()

internal suspend fun awaitNotification(
    description: String,
    predicate: (Notification) -> Boolean,
): StatusBarNotification {
    var match: StatusBarNotification? = null
    awaitCondition(description) {
        match = activeNotifications().firstOrNull { predicate(it.notification) }
        match != null
    }
    return checkNotNull(match)
}

internal suspend fun awaitCondition(
    description: String,
    timeoutMillis: Long = 5_000,
    condition: () -> Boolean,
) {
    val matched =
        withTimeoutOrNull(timeoutMillis) {
            while (!condition()) delay(25)
            true
        }
    if (matched != true) fail("Timed out waiting for $description")
}

internal fun Notification.sendAction(label: String) {
    val action =
        actions?.firstOrNull { it.title?.toString() == label }
            ?: throw AssertionError(
                "notification has no action \"$label\": ${actions?.map { it.title }}",
            )
    action.actionIntent.send()
}

internal fun Notification.text(): String = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()

internal fun shellOutput(command: String): String {
    val descriptor =
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
    return descriptor.use { parcel ->
        FileInputStream(parcel.fileDescriptor).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}

abstract class InstrumentedAppTest {
    @org.junit.Before
    fun resetApplicationState() {
        resetTargetApp()
    }
}
