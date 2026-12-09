package io.github.dgproman.pihome.ui.house

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.update.UpdateState

/** A newer app the hub offers, above the house, while there is one. */
@Composable
fun UpdateBanner(
    update: UpdateState,
    onUpdate: () -> Unit,
) {
    val app =
        when (update) {
            UpdateState.None -> return
            is UpdateState.Available -> update.app
            is UpdateState.Downloading -> update.app
        }
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    text =
                        app.versionName?.let { stringResource(R.string.update_available, it) }
                            ?: stringResource(R.string.update_available_unnamed),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                if (update is UpdateState.Downloading) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    Button(onClick = onUpdate) { Text(stringResource(R.string.update_install)) }
                }
            }
            if (update is UpdateState.Downloading) {
                Text(stringResource(R.string.update_downloading), style = MaterialTheme.typography.bodySmall)
            }
            if (update is UpdateState.Available && update.failed) {
                Text(
                    stringResource(R.string.update_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
