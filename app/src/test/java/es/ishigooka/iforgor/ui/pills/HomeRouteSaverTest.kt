package es.ishigooka.iforgor.ui.pills

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeRouteSaverTest {
    private object EverythingSaveable : SaverScope {
        override fun canBeSaved(value: Any): Boolean = true
    }

    @Test
    fun `every route round-trips`() {
        val routes =
            listOf(
                HomeRoute.List,
                HomeRoute.NewPill,
                HomeRoute.EditPill(42L),
                HomeRoute.Settings,
                HomeRoute.Backup,
                HomeRoute.History,
            )

        for (route in routes) {
            val saved = with(HomeRouteSaver) { with(EverythingSaveable) { save(route) } }
            assertEquals(route, HomeRouteSaver.restore(saved ?: error("route did not save")))
        }
    }

    @Test
    fun `an unknown route restores to the list`() {
        assertEquals(HomeRoute.List, HomeRouteSaver.restore(listOf("??")))
    }
}
