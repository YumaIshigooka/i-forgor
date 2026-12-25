package es.ishigooka.iforgor

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import es.ishigooka.iforgor.domain.SnapshotReadState
import es.ishigooka.iforgor.home.HomeRoute
import es.ishigooka.iforgor.home.HomeRouteCodec
import es.ishigooka.iforgor.home.PillHome
import es.ishigooka.iforgor.ui.permissions.Permissions
import es.ishigooka.iforgor.ui.pills.PillApp
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var permissions by mutableStateOf(Permissions())
    private var requestedNotifications = false
    private lateinit var home: PillHome

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshPermissions()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestedNotifications = savedInstanceState?.getBoolean(KEY_NOTIFICATION_REQUESTED) ?: false
        refreshPermissions()
        // Boot catch-up belongs to the user-open path, not
        // Application.onCreate: an alarm-delivered process start must not run
        // boot materialization concurrently with onAlarm. Boot/time/zone
        // broadcasts keep using BootReceiver. Only a fresh Activity create
        // runs it; a configuration-change recreation must not repeat it.
        val app = application as IForgorApp
        val initialRoute =
            savedInstanceState
                ?.getStringArrayList(KEY_HOME_ROUTE)
                ?.let(HomeRouteCodec::decode)
                ?: HomeRoute.List
        home = app.container.pillHome(initialRoute)
        if (savedInstanceState == null) {
            app.appScope.launch { app.container.runtime.onBoot(allowService = false) }
        } else if (home.reads.readState.value != SnapshotReadState.Loaded) {
            // A process-death restore starts with a fresh container and no
            // snapshot; a rotation keeps the published snapshot and does not
            // read again.
            home.reads.retry()
        }
        setContent {
            IForgorTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    PillApp(
                        home = home,
                        permissions = permissions,
                        onRequestNotifications = ::requestNotifications,
                        onRequestExactAlarms = ::requestExactAlarms,
                        onRequestFullScreen = ::requestFullScreen,
                        modifier = Modifier.padding(innerPadding),
                    )
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !permissions.notifications &&
            !requestedNotifications
        ) {
            requestedNotifications = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(KEY_HOME_ROUTE, HomeRouteCodec.encode(home.route.value))
        outState.putBoolean(KEY_NOTIFICATION_REQUESTED, requestedNotifications)
    }

    private fun refreshPermissions() {
        val notifications = NotificationManagerCompat.from(this).areNotificationsEnabled()
        val alarmManager = getSystemService(AlarmManager::class.java)
        val exact =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        val fullScreen =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        permissions = Permissions(notifications, exact, fullScreen)
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (
                !requestedNotifications ||
                    shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            )
        ) {
            requestedNotifications = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startSettings(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
            )
        }
    }

    private fun startSettings(intent: Intent) {
        runCatching { startActivity(intent) }
    }

    private fun requestExactAlarms() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            startSettings(
                Intent(
                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    "package:$packageName".toUri(),
                ),
            )
        }
    }

    private fun requestFullScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startSettings(
                Intent(
                    Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                    "package:$packageName".toUri(),
                ),
            )
        }
    }
}

private const val KEY_NOTIFICATION_REQUESTED = "notification_requested"
private const val KEY_HOME_ROUTE = "home_route"
