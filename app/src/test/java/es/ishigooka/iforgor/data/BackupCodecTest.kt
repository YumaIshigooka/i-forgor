package es.ishigooka.iforgor.data

import es.ishigooka.iforgor.backup.BackupError
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class BackupCodecTest {
    private fun sampleBackup(): BackupData {
        val hostile =
            "\"double\" 'single' \\ backslash -- ; DROP TABLE pills; -- % _ " +
                "\nline two\tcontrol\u0000 separator\u2028 🧪 " +
                "x".repeat(10_000)
        val pills =
            listOf(
                BackupPill(
                    pill =
                        Pill(
                            id = 7,
                            name = "Aspirin \"500\" -- ; % _\n🧪",
                            strength = "500 mg; --",
                            notes = hostile,
                            colorArgb = 0xFF336699.toInt(),
                            stockCount = 30,
                            unitsPerDose = 2,
                            ringStyle = RingStyle.FULL_SCREEN,
                            active = false,
                        ),
                    createdAt = Instant.parse("2026-11-01T09:30:00Z"),
                ),
                BackupPill(
                    pill = Pill(id = 9, name = "Vitamin D"),
                    createdAt = Instant.parse("2026-11-02T10:00:00Z"),
                ),
            )
        val rules =
            listOf(
                AlarmRule(
                    id = 3,
                    pillId = 7,
                    defaultTime = LocalTime.of(8, 0),
                    overrides = mapOf(DayOfWeek.SATURDAY to LocalTime.of(10, 30)),
                    enabled = true,
                    startDate = LocalDate.of(2026, 12, 1),
                    endDate = LocalDate.of(2027, 1, 31),
                ),
                AlarmRule(
                    id = 5,
                    pillId = 9,
                    defaultTime = LocalTime.of(20, 45),
                    enabled = false,
                ),
            )
        val doses =
            listOf(
                Dose(
                    id = 100,
                    ruleId = 3,
                    pillId = 7,
                    localDate = LocalDate.of(2026, 12, 7),
                    scheduledAt = Instant.parse("2026-12-07T07:00:00Z"),
                    status = DoseStatus.PENDING,
                    snoozedUntil = Instant.parse("2026-12-07T07:10:00Z"),
                    autoSnoozeCount = 2,
                    snoozeCount = 3,
                ),
                Dose(
                    id = 101,
                    ruleId = 3,
                    pillId = 7,
                    localDate = LocalDate.of(2026, 12, 6),
                    scheduledAt = Instant.parse("2026-12-06T07:00:00Z"),
                    status = DoseStatus.TAKEN,
                    actedAt = Instant.parse("2026-12-06T07:05:00Z"),
                ),
                Dose(
                    id = 102,
                    ruleId = 5,
                    pillId = 9,
                    localDate = LocalDate.of(2026, 12, 7),
                    scheduledAt = Instant.parse("2026-12-07T19:45:00Z"),
                    status = DoseStatus.SKIPPED,
                    actedAt = Instant.parse("2026-12-07T20:00:00Z"),
                ),
                Dose(
                    id = 103,
                    ruleId = 5,
                    pillId = 9,
                    localDate = LocalDate.of(2026, 12, 6),
                    scheduledAt = Instant.parse("2026-12-06T19:45:00Z"),
                    status = DoseStatus.MISSED,
                    actedAt = Instant.parse("2026-12-06T20:00:00Z"),
                ),
                Dose(
                    id = 104,
                    ruleId = 99,
                    pillId = 99,
                    archivedPillName = "Deleted aspirin",
                    localDate = LocalDate.of(2026, 12, 5),
                    scheduledAt = Instant.parse("2026-12-05T07:00:00Z"),
                    status = DoseStatus.TAKEN,
                    actedAt = Instant.parse("2026-12-05T07:05:00Z"),
                ),
            )
        val settings =
            AlarmSettings(
                graceMinutes = 5,
                ringTimeoutSeconds = 1800,
                defaultSnoozeMinutes = 15,
                autoSnoozeBaseMinutes = 30,
                autoSnoozeMax = 7,
                widgetMaxItems = 4,
            )
        return BackupData(
            database = BackupDatabase(pills = pills, rules = rules, doses = doses),
            settings = settings,
        )
    }

    private fun encodedWith(change: (JSONObject) -> Unit): String {
        val root = JSONObject(BackupCodec.encode(sampleBackup()))
        change(root)
        return root.toString()
    }

    private fun errorOf(text: String): BackupError =
        assertThrows(BackupException::class.java) {
            BackupCodec.decode(text)
        }.error

    @Test
    fun `P32 backup JSON round-trips every field including hostile text`() {
        val original = sampleBackup()

        val decoded = BackupCodec.decode(BackupCodec.encode(original))

        assertEquals(original, decoded)
    }

    @Test
    fun `a v1 backup without widgetMaxItems defaults to two`() {
        val root = JSONObject(BackupCodec.encode(sampleBackup()))
        root.getJSONObject("settings").remove("widgetMaxItems")

        val decoded = BackupCodec.decode(root.toString())

        assertEquals(AlarmSettings.DEFAULT_WIDGET_MAX_ITEMS, decoded.settings.widgetMaxItems)
    }

    @Test
    fun `a v1 backup without archivedPillName decodes as null`() {
        val root = JSONObject(BackupCodec.encode(sampleBackup()))
        val doses = root.getJSONArray("doses")
        for (index in 0 until doses.length()) {
            doses.getJSONObject(index).remove("archivedPillName")
        }

        val decoded = BackupCodec.decode(root.toString())

        assertNull(
            decoded.database.doses
                .first()
                .archivedPillName,
        )
    }

    @Test
    fun `P33 unsupported older and newer versions are rejected`() {
        assertEquals(BackupError.OLDER_VERSION, errorOf(encodedWith { it.put("version", 0) }))
        assertEquals(BackupError.NEWER_VERSION, errorOf(encodedWith { it.put("version", 2) }))
    }

    @Test
    fun `P33 missing and non-integer versions are rejected`() {
        assertEquals(BackupError.INVALID_VERSION, errorOf(encodedWith { it.remove("version") }))
        assertEquals(BackupError.INVALID_VERSION, errorOf(encodedWith { it.put("version", "1") }))
        assertEquals(BackupError.INVALID_VERSION, errorOf(encodedWith { it.put("version", 1.5) }))
    }

    @Test
    fun `P34 malformed and unknown-format documents are rejected`() {
        val valid = BackupCodec.encode(sampleBackup())
        for (text in listOf("", "not json", "[]", "{}", "$valid trailing")) {
            assertEquals("for <$text>", BackupError.INVALID_FORMAT, errorOf(text))
        }
        assertEquals(
            BackupError.INVALID_FORMAT,
            errorOf(encodedWith { it.put("format", "another-app-backup") }),
        )
    }

    @Test
    fun `P34 invalid field values are rejected`() {
        val invalidCases =
            listOf(
                encodedWith { it.getJSONArray("doses").getJSONObject(0).put("status", "LOST") },
                encodedWith { it.getJSONArray("doses").getJSONObject(0).put("localDate", "2026-12-99") },
                encodedWith {
                    it.getJSONArray("doses").getJSONObject(0).put("scheduledAt", Instant.MAX.toString())
                },
                encodedWith { it.getJSONArray("pills").getJSONObject(0).put("name", " ") },
                encodedWith { it.getJSONArray("pills").getJSONObject(0).put("unitsPerDose", 0) },
                encodedWith { it.getJSONObject("settings").put("graceMinutes", 999) },
                encodedWith { it.getJSONObject("settings").put("widgetMaxItems", 99) },
                encodedWith { it.remove("pills") },
            )

        for (text in invalidCases) {
            assertEquals(BackupError.INVALID_DATA, errorOf(text))
        }
    }

    @Test
    fun `P43 the codec enforces the import envelope`() {
        val invalidCases =
            listOf(
                encodedWith { it.getJSONArray("pills").getJSONObject(0).put("id", Long.MAX_VALUE) },
                encodedWith {
                    it.getJSONArray("pills").getJSONObject(0).put("name", "x".repeat(BackupLimits.MAX_NAME_LENGTH + 1))
                },
                encodedWith {
                    it.getJSONArray("rules").getJSONObject(0).put("startDate", "+300000000-01-01")
                },
                encodedWith {
                    it.getJSONArray("rules").getJSONObject(0).put("startDate", "2028-01-01")
                },
                encodedWith {
                    it.getJSONArray("doses").getJSONObject(0).put("localDate", LocalDate.MAX.toString())
                },
                encodedWith {
                    it.getJSONArray("doses").getJSONObject(4).put(
                        "archivedPillName",
                        "x".repeat(BackupLimits.MAX_NAME_LENGTH + 1),
                    )
                },
                encodedWith {
                    it.getJSONArray("doses").getJSONObject(1).put("archivedPillName", "Still live")
                },
            )

        for (text in invalidCases) {
            assertEquals(BackupError.INVALID_DATA, errorOf(text))
        }
    }

    @Test
    fun `P43 custom ring sound fields are ignored on import`() {
        val decoded =
            BackupCodec.decode(
                encodedWith {
                    it.getJSONArray("pills").getJSONObject(0).put("soundPath", "content://media/sound")
                },
            )

        assertNull(
            decoded.database.pills
                .first { it.pill.id == 7L }
                .pill.soundPath,
        )
    }

    @Test
    fun `P44 the codec rejects a pending dose without its rule`() {
        assertEquals(
            BackupError.INVALID_DATA,
            errorOf(encodedWith { it.put("rules", JSONArray()) }),
        )
    }

    @Test
    fun `P39 an invalid backup graph is rejected by the codec`() {
        assertEquals(
            BackupError.INVALID_DATA,
            errorOf(encodedWith { it.getJSONArray("rules").getJSONObject(0).put("pillId", 999L) }),
        )
        assertEquals(
            BackupError.INVALID_DATA,
            errorOf(
                encodedWith {
                    it.getJSONArray("pills").getJSONObject(1).put("id", 7L)
                },
            ),
        )
    }
}
