package es.ishigooka.iforgor.home

/** The home screen's route; typed so Back policy and state cannot drift. */
sealed interface HomeRoute {
    data object List : HomeRoute

    data object NewPill : HomeRoute

    data class EditPill(
        val pillId: Long,
    ) : HomeRoute

    data object Settings : HomeRoute

    data object Backup : HomeRoute
}

/** Encodes the home route for Activity saved-state restoration. */
object HomeRouteCodec {
    private const val LIST = "list"
    private const val NEW = "new"
    private const val EDIT = "edit"
    private const val SETTINGS = "settings"
    private const val BACKUP = "backup"

    fun encode(route: HomeRoute): ArrayList<String> =
        when (route) {
            HomeRoute.List -> arrayListOf(LIST)
            HomeRoute.NewPill -> arrayListOf(NEW)
            is HomeRoute.EditPill -> arrayListOf(EDIT, route.pillId.toString())
            HomeRoute.Settings -> arrayListOf(SETTINGS)
            HomeRoute.Backup -> arrayListOf(BACKUP)
        }

    fun decode(saved: List<String>): HomeRoute =
        when (saved.firstOrNull()) {
            NEW -> HomeRoute.NewPill
            EDIT ->
                saved
                    .getOrNull(1)
                    ?.toLongOrNull()
                    ?.let { HomeRoute.EditPill(it) }
                    ?: HomeRoute.List

            SETTINGS -> HomeRoute.Settings
            BACKUP -> HomeRoute.Backup
            else -> HomeRoute.List
        }
}
