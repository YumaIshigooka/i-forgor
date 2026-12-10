package es.ishigooka.iforgor.ui.pills

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

class PillDraftSaverTest {
    private object EverythingSaveable : SaverScope {
        override fun canBeSaved(value: Any): Boolean = true
    }

    @Test
    fun `the saver round-trips every field of the draft`() {
        val draft =
            PillDraft(
                id = 7L,
                name = "Aspirin",
                strength = "100 mg",
                notes = "after food",
                units = "2",
                active = false,
                reminders =
                    listOf(
                        ReminderDraft(
                            id = 3L,
                            time = LocalTime.of(6, 5),
                            enabled = false,
                            overrides = mapOf(DayOfWeek.MONDAY to LocalTime.of(7, 0)),
                            startDate = LocalDate.of(2026, 1, 2),
                            endDate = LocalDate.of(2026, 2, 3),
                        ),
                        ReminderDraft(time = LocalTime.of(20, 0)),
                    ),
            )

        val saved = with(PillDraftSaver) { with(EverythingSaveable) { save(draft) } }

        val restored = PillDraftSaver.restore(saved ?: error("the draft did not save"))

        assertEquals(draft, restored)
    }
}
