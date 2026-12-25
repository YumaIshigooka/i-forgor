package es.ishigooka.iforgor.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.SnapshotReadState

/**
 * The snapshot read presentation policy for every screen.
 *
 * Loading shows a spinner. A failed read shows [errorMessage], Retry, and an
 * optional dismiss action. A loaded read renders nothing and returns false.
 * The caller returns when this returns true, so empty content and its "nothing
 * here" copy cannot render before a read succeeds.
 */
@Composable
fun snapshotReadGate(
    readState: SnapshotReadState,
    errorMessage: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    dismissLabel: String? = null,
): Boolean {
    when (readState) {
        SnapshotReadState.Loaded -> return false

        SnapshotReadState.Loading -> {
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        SnapshotReadState.Failed -> {
            Column(
                modifier = modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                Button(onClick = onRetry) {
                    Text(stringResource(R.string.action_retry))
                }
                if (onDismiss != null && dismissLabel != null) {
                    TextButton(onClick = onDismiss) {
                        Text(dismissLabel)
                    }
                }
            }
        }
    }
    return true
}
