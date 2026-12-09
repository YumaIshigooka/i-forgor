package es.ishigooka.iforgor

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var permissions by mutableStateOf(PermissionState())
    private var requestedNotifications = false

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
        if (savedInstanceState == null) {
            val app = application as IForgorApp
            app.appScope.launch { app.container.runtime.onBoot(allowService = false) }
        }
        setContent {
            IForgorTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    PermissionScreen(
                        permissions = permissions,
                        onNotifications = ::requestNotifications,
                        onExactAlarms = ::requestExactAlarms,
                        onFullScreen = ::requestFullScreen,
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
        permissions = PermissionState(notifications, exact, fullScreen)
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

private data class PermissionState(
    val notifications: Boolean = true,
    val exactAlarms: Boolean = true,
    val fullScreen: Boolean = true,
)

@Composable
private fun PermissionScreen(
    permissions: PermissionState,
    onNotifications: () -> Unit,
    onExactAlarms: () -> Unit,
    onFullScreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.app_status),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (!permissions.notifications) {
            Text(
                text = stringResource(R.string.permission_notifications_title),
                modifier = Modifier.semantics { heading() },
            )
            Button(onClick = onNotifications) {
                Text(stringResource(R.string.permission_allow_notifications))
            }
        }
        if (!permissions.exactAlarms) {
            Text(
                text = stringResource(R.string.permission_exact_title),
                modifier = Modifier.semantics { heading() },
            )
            Button(onClick = onExactAlarms) {
                Text(stringResource(R.string.permission_allow_exact))
            }
        }
        if (!permissions.fullScreen) {
            Text(
                text = stringResource(R.string.permission_full_screen_title),
                modifier = Modifier.semantics { heading() },
            )
            Button(onClick = onFullScreen) {
                Text(stringResource(R.string.permission_allow_full_screen))
            }
        }
        if (permissions.notifications && permissions.exactAlarms && permissions.fullScreen) {
            Text(stringResource(R.string.permission_ready))
        }
    }
}
