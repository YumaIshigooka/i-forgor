package es.ishigooka.iforgor.data

import es.ishigooka.iforgor.backup.BackupError
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * The one versioned JSON shape for backups.
 *
 * Version 1 is a flat object: `format`, `version`, `pills`, `rules`, `doses`
 * and `settings`. Ids are preserved because rules and doses refer to them;
 * instants are ISO-8601 strings; rule times are `HH:mm`. The codec validates
 * shape, versions, domain invariants and referential rules before returning a
 * [BackupData]; callers never see a partially decoded document. A dose's
 * `archivedPillName` is optional for older v1 backups.
 */
object BackupCodec {
    const val FORMAT = "i-forgor-backup"
    const val VERSION = 1

    private const val KEY_FORMAT = "format"
    private const val KEY_VERSION = "version"
    private const val KEY_PILLS = "pills"
    private const val KEY_RULES = "rules"
    private const val KEY_DOSES = "doses"
    private const val KEY_SETTINGS = "settings"

    fun encode(data: BackupData): String {
        val root = JSONObject()
        root.put(KEY_FORMAT, FORMAT)
        root.put(KEY_VERSION, VERSION)
        root.put(
            KEY_PILLS,
            JSONArray().apply {
                data.database.pills.forEach { put(encodePill(it)) }
            },
        )
        root.put(
            KEY_RULES,
            JSONArray().apply {
                data.database.rules.forEach { put(encodeRule(it)) }
            },
        )
        root.put(
            KEY_DOSES,
            JSONArray().apply {
                data.database.doses.forEach { put(encodeDose(it)) }
            },
        )
        root.put(KEY_SETTINGS, encodeSettings(data.settings))
        return try {
            root.toString(2)
        } catch (error: JSONException) {
            throw BackupException(BackupError.INVALID_DATA, error)
        }
    }

    fun decode(text: String): BackupData {
        val root = parseRoot(text)
        val format = root.opt(KEY_FORMAT) as? String
        if (format != FORMAT) throw BackupException(BackupError.INVALID_FORMAT)

        val version = root.requireVersion()
        when {
            version < VERSION -> throw BackupException(BackupError.OLDER_VERSION)
            version > VERSION -> throw BackupException(BackupError.NEWER_VERSION)
        }

        return try {
            val database =
                BackupDatabase(
                    pills = root.requireArray(KEY_PILLS).mapObjects(::decodePill),
                    rules = root.requireArray(KEY_RULES).mapObjects(::decodeRule),
                    doses = root.requireArray(KEY_DOSES).mapObjects(::decodeDose),
                )
            BackupData(
                database = database,
                settings = decodeSettings(root.requireObject(KEY_SETTINGS)),
            )
        } catch (error: BackupException) {
            throw error
        } catch (error: Exception) {
            throw BackupException(BackupError.INVALID_DATA, error)
        }
    }

    private fun parseRoot(text: String): JSONObject =
        try {
            val tokener = JSONTokener(text)
            val value = tokener.nextValue()
            if (value !is JSONObject || tokener.nextClean() != '\u0000') {
                throw BackupException(BackupError.INVALID_FORMAT)
            }
            value
        } catch (error: BackupException) {
            throw error
        } catch (error: Exception) {
            throw BackupException(BackupError.INVALID_FORMAT, error)
        }

    private fun JSONObject.requireVersion(): Long =
        when (val value = opt(KEY_VERSION)) {
            is Int -> value.toLong()
            is Long -> value
            else -> throw BackupException(BackupError.INVALID_VERSION)
        }

    // ---------------------------------------------------------------- encode

    private fun encodePill(stored: BackupPill): JSONObject {
        val pill = stored.pill
        return JSONObject().apply {
            put("id", pill.id)
            put("name", pill.name)
            putNullable("strength", pill.strength)
            putNullable("notes", pill.notes)
            put("colorArgb", pill.colorArgb)
            putNullable("stockCount", pill.stockCount)
            put("unitsPerDose", pill.unitsPerDose)
            // Custom ring sounds are device-local grants; v1 does not carry them.
            put("ringStyle", pill.ringStyle.name)
            put("active", pill.active)
            put("createdAt", stored.createdAt.toString())
        }
    }

    private fun encodeRule(rule: AlarmRule): JSONObject =
        JSONObject().apply {
            put("id", rule.id)
            put("pillId", rule.pillId)
            put("defaultTime", rule.defaultTime.toString())
            put(
                "overrides",
                JSONObject().apply {
                    DayOfWeek.entries.forEach { day ->
                        rule.overrides[day]?.let { put(day.name, it.toString()) }
                    }
                },
            )
            put("enabled", rule.enabled)
            putNullable("startDate", rule.startDate?.toString())
            putNullable("endDate", rule.endDate?.toString())
        }

    private fun encodeDose(dose: Dose): JSONObject =
        JSONObject().apply {
            put("id", dose.id)
            put("ruleId", dose.ruleId)
            put("pillId", dose.pillId)
            putNullable("archivedPillName", dose.archivedPillName)
            put("localDate", dose.localDate.toString())
            put("scheduledAt", dose.scheduledAt.toString())
            put("status", dose.status.name)
            putNullable("actedAt", dose.actedAt?.toString())
            putNullable("snoozedUntil", dose.snoozedUntil?.toString())
            put("autoSnoozeCount", dose.autoSnoozeCount)
            put("snoozeCount", dose.snoozeCount)
        }

    private fun encodeSettings(settings: AlarmSettings): JSONObject =
        JSONObject().apply {
            put("graceMinutes", settings.graceMinutes)
            put("ringTimeoutSeconds", settings.ringTimeoutSeconds)
            put("defaultSnoozeMinutes", settings.defaultSnoozeMinutes)
            put("autoSnoozeBaseMinutes", settings.autoSnoozeBaseMinutes)
            put("autoSnoozeMax", settings.autoSnoozeMax)
            put("widgetMaxItems", settings.widgetMaxItems)
        }

    // ---------------------------------------------------------------- decode

    private fun decodePill(json: JSONObject): BackupPill =
        BackupPill(
            pill =
                Pill(
                    id = json.requireLong("id"),
                    name = json.requireString("name"),
                    strength = json.requireStringOrNull("strength"),
                    notes = json.requireStringOrNull("notes"),
                    colorArgb = json.requireInt("colorArgb"),
                    stockCount = json.requireIntOrNull("stockCount"),
                    unitsPerDose = json.requireInt("unitsPerDose"),
                    ringStyle = parseEnum<RingStyle>(json.requireString("ringStyle")),
                    active = json.requireBoolean("active"),
                ),
            createdAt = parseInstant(json.requireString("createdAt")),
        )

    private fun decodeRule(json: JSONObject): AlarmRule {
        val overridesJson = json.requireObject("overrides")
        val overrides =
            buildMap {
                val days = overridesJson.keys()
                while (days.hasNext()) {
                    val dayName = days.next()
                    val day =
                        DayOfWeek.entries.firstOrNull { it.name == dayName }
                            ?: throw BackupException(BackupError.INVALID_DATA)
                    put(day, parseTime(overridesJson.requireString(dayName)))
                }
            }
        return AlarmRule(
            id = json.requireLong("id"),
            pillId = json.requireLong("pillId"),
            defaultTime = parseTime(json.requireString("defaultTime")),
            overrides = overrides,
            enabled = json.requireBoolean("enabled"),
            startDate = json.requireStringOrNull("startDate")?.let(::parseDate),
            endDate = json.requireStringOrNull("endDate")?.let(::parseDate),
        )
    }

    private fun decodeDose(json: JSONObject): Dose =
        Dose(
            id = json.requireLong("id"),
            ruleId = json.requireLong("ruleId"),
            pillId = json.requireLong("pillId"),
            archivedPillName =
                if (json.has("archivedPillName")) {
                    json.requireStringOrNull("archivedPillName")
                } else {
                    null
                },
            localDate = parseDate(json.requireString("localDate")),
            scheduledAt = parseInstant(json.requireString("scheduledAt")),
            status = parseEnum<DoseStatus>(json.requireString("status")),
            actedAt = json.requireStringOrNull("actedAt")?.let(::parseInstant),
            snoozedUntil = json.requireStringOrNull("snoozedUntil")?.let(::parseInstant),
            autoSnoozeCount = json.requireInt("autoSnoozeCount"),
            snoozeCount = json.requireInt("snoozeCount"),
        )

    private fun decodeSettings(json: JSONObject): AlarmSettings =
        AlarmSettings(
            graceMinutes = json.requireInt("graceMinutes"),
            ringTimeoutSeconds = json.requireInt("ringTimeoutSeconds"),
            defaultSnoozeMinutes = json.requireInt("defaultSnoozeMinutes"),
            autoSnoozeBaseMinutes = json.requireInt("autoSnoozeBaseMinutes"),
            autoSnoozeMax = json.requireInt("autoSnoozeMax"),
            // Backups written before this setting existed keep the old
            // two-item widget default; the field is optional for v1.
            widgetMaxItems =
                if (json.has("widgetMaxItems")) {
                    json.requireInt("widgetMaxItems")
                } else {
                    AlarmSettings.DEFAULT_WIDGET_MAX_ITEMS
                },
        )

    // ---------------------------------------------------------------- helpers

    private fun <T> JSONArray.mapObjects(transform: (JSONObject) -> T): List<T> =
        buildList {
            for (index in 0 until length()) {
                val value = optJSONObject(index) ?: invalidData("array item is not an object")
                add(transform(value))
            }
        }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String): T =
        enumValues<T>().firstOrNull { it.name == raw } ?: invalidData("unknown $raw")

    private fun parseTime(raw: String): LocalTime =
        try {
            LocalTime.parse(raw)
        } catch (error: Exception) {
            throw BackupException(BackupError.INVALID_DATA, error)
        }

    private fun parseDate(raw: String): LocalDate =
        try {
            LocalDate.parse(raw)
        } catch (error: Exception) {
            throw BackupException(BackupError.INVALID_DATA, error)
        }

    private fun parseInstant(raw: String): Instant =
        try {
            Instant.parse(raw)
        } catch (error: Exception) {
            throw BackupException(BackupError.INVALID_DATA, error)
        }

    private fun JSONObject.requireString(key: String): String =
        opt(key) as? String ?: invalidData("$key must be a string")

    private fun JSONObject.requireStringOrNull(key: String): String? = if (isNull(key)) null else requireString(key)

    private fun JSONObject.requireInt(key: String): Int {
        val value = opt(key)
        return when (value) {
            is Int -> value
            is Long ->
                if (value in Int.MIN_VALUE..Int.MAX_VALUE) {
                    value.toInt()
                } else {
                    invalidData("$key is out of range")
                }

            else -> invalidData("$key must be an integer")
        }
    }

    private fun JSONObject.requireIntOrNull(key: String): Int? = if (isNull(key)) null else requireInt(key)

    private fun JSONObject.requireLong(key: String): Long =
        when (val value = opt(key)) {
            is Int -> value.toLong()
            is Long -> value
            else -> invalidData("$key must be an integer")
        }

    private fun JSONObject.requireBoolean(key: String): Boolean =
        opt(key) as? Boolean ?: invalidData("$key must be a boolean")

    private fun JSONObject.requireArray(key: String): JSONArray =
        opt(key) as? JSONArray ?: invalidData("$key must be an array")

    private fun JSONObject.requireObject(key: String): JSONObject =
        opt(key) as? JSONObject ?: invalidData("$key must be an object")

    private fun JSONObject.putNullable(
        key: String,
        value: Any?,
    ) {
        put(key, value ?: JSONObject.NULL)
    }

    private fun invalidData(message: String): Nothing =
        throw BackupException(BackupError.INVALID_DATA, IllegalArgumentException(message))
}
