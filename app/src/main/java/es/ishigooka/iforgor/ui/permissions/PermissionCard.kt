package es.ishigooka.iforgor.ui.permissions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R

/** The three runtime capabilities the alarm path needs; missing ones are explained inline. */
data class Permissions(
    val notifications: Boolean = true,
    val exactAlarms: Boolean = true,
    val fullScreen: Boolean = true,
) {
    val allGranted: Boolean get() = notifications && exactAlarms && fullScreen
}

/**
 * A non-blocking permission checklist. Scheduling stays possible while a
 * permission is missing, so a user can set pills up and grant access later;
 * the list keeps the card visible until every item is granted.
 */
@Composable
fun PermissionCard(
    permissions: Permissions,
    onNotifications: () -> Unit,
    onExactAlarms: () -> Unit,
    onFullScreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (permissions.allGranted) return
    Card(modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.permission_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            if (!permissions.notifications) {
                Text(stringResource(R.string.permission_notifications_title))
                Button(onClick = onNotifications) {
                    Text(stringResource(R.string.permission_allow_notifications))
                }
            }
            if (!permissions.exactAlarms) {
                Text(stringResource(R.string.permission_exact_title))
                Button(onClick = onExactAlarms) {
                    Text(stringResource(R.string.permission_allow_exact))
                }
            }
            if (!permissions.fullScreen) {
                Text(stringResource(R.string.permission_full_screen_title))
                Button(onClick = onFullScreen) {
                    Text(stringResource(R.string.permission_allow_full_screen))
                }
            }
        }
    }
}
