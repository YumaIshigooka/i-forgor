package es.ishigooka.iforgor.ui.pills

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

/** The home screen's route; typed so Back policy and state cannot drift. */
sealed interface HomeRoute {
    data object List : HomeRoute

    data object NewPill : HomeRoute

    data class EditPill(
        val pillId: Long,
    ) : HomeRoute

    data object Settings : HomeRoute

    data object Backup : HomeRoute

    data object History : HomeRoute
}

val HomeRouteSaver: Saver<HomeRoute, Any> =
    listSaver(
        save = { route ->
            when (route) {
                HomeRoute.List -> listOf("list")
                HomeRoute.NewPill -> listOf("new")
                is HomeRoute.EditPill -> listOf("edit", route.pillId)
                HomeRoute.Settings -> listOf("settings")
                HomeRoute.Backup -> listOf("backup")
                HomeRoute.History -> listOf("history")
            }
        },
        restore = { saved ->
            when (saved[0]) {
                "new" -> HomeRoute.NewPill
                "edit" -> HomeRoute.EditPill(saved[1] as Long)
                "settings" -> HomeRoute.Settings
                "backup" -> HomeRoute.Backup
                "history" -> HomeRoute.History
                else -> HomeRoute.List
            }
        },
    )
