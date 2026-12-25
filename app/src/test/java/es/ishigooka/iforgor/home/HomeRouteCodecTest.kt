package es.ishigooka.iforgor.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeRouteCodecTest {
    @Test
    fun `every route round-trips`() {
        val routes =
            listOf(
                HomeRoute.List,
                HomeRoute.NewPill,
                HomeRoute.EditPill(42L),
                HomeRoute.Settings,
                HomeRoute.Backup,
            )

        for (route in routes) {
            assertEquals(route, HomeRouteCodec.decode(HomeRouteCodec.encode(route)))
        }
    }

    @Test
    fun `an unknown route restores to the list`() {
        assertEquals(HomeRoute.List, HomeRouteCodec.decode(listOf("??")))
    }

    @Test
    fun `an edit route without an id restores to the list`() {
        assertEquals(HomeRoute.List, HomeRouteCodec.decode(listOf("edit")))
        assertEquals(HomeRoute.List, HomeRouteCodec.decode(listOf("edit", "nope")))
    }
}
