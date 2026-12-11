package io.github.dgproman.pihome.ui.house

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.house.RelayRow
import io.github.dgproman.pihome.hub.AutomationRule
import java.time.ZoneId

/**
 * The settings sheet of the relay [openId], if any, and the question before its
 * automation goes off. Closes itself once that relay is gone.
 */
@Composable
fun RelaySettingsHost(
    rows: List<RelayRow>,
    zone: ZoneId,
    rules: List<AutomationRule>,
    relayNames: Map<String, String>,
    sensorNames: Map<String, String>,
    openId: String?,
    onClose: () -> Unit,
    onTurnOnFor: (String, Int) -> Unit,
    onLimit: (String, Int?) -> Unit,
    onAutomatic: (String, Boolean) -> Unit,
) {
    // The relay whose automation is about to be turned off, while that is being asked.
    var confirming by rememberSaveable { mutableStateOf<String?>(null) }

    if (openId != null) {
        val row = rows.find { it.relay.id == openId }
        if (row == null) {
            LaunchedEffect(openId) { onClose() }
        } else {
            RelaySettings(
                row = row,
                zone = zone,
                rules = rules.filter { it.action.relay == openId },
                relayNames = relayNames,
                sensorNames = sensorNames,
                onTurnOnFor = { seconds -> onTurnOnFor(openId, seconds) },
                onLimit = { seconds -> onLimit(openId, seconds) },
                // Back on at once: it switches nothing. Off is asked first, because the light goes off with it.
                onAutomatic = { automatic -> if (automatic) onAutomatic(openId, true) else confirming = openId },
                onDismiss = onClose,
            )
        }
    }

    confirming?.let { id ->
        val label = relayNames[id] ?: id
        // A dialog, so that the light going off as well is said before anything is sent.
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(stringResource(R.string.automation_off_title, label)) },
            text = { Text(stringResource(R.string.automation_off_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = null
                    onAutomatic(id, false)
                }) { Text(stringResource(R.string.automation_turn_off)) }
            },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text(stringResource(R.string.automation_keep)) } },
        )
    }
}
