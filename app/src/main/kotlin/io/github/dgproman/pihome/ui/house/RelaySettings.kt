package io.github.dgproman.pihome.ui.house

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.house.RelayRow
import io.github.dgproman.pihome.house.spanOf
import io.github.dgproman.pihome.hub.AutomationRule
import java.time.ZoneId

/** What "switch on for" offers, in seconds. */
internal val TIMER_CHOICES = listOf(5 * 60, 10 * 60, 20 * 60, 60 * 60)

/** What "never on longer than" offers, in seconds. */
internal val LIMIT_CHOICES = listOf(30 * 60, 60 * 60, 2 * 60 * 60, 4 * 60 * 60)

/** One relay's settings, in a sheet opened by holding its card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelaySettings(
    row: RelayRow,
    zone: ZoneId,
    rules: List<AutomationRule>,
    relayNames: Map<String, String>,
    sensorNames: Map<String, String>,
    onTurnOnFor: (Int) -> Unit,
    onLimit: (Int?) -> Unit,
    onAutomatic: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val relay = row.relay
    val enabled = !row.pending
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column {
                Text(relay.label, style = MaterialTheme.typography.titleLarge)
                Text(
                    relayStatus(row, zone),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                problemOf(row)?.let { Problem(stringResource(it)) }
            }

            Setting(stringResource(R.string.timer_title), stringResource(R.string.timer_note)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TIMER_CHOICES.forEach { seconds ->
                        AssistChip(
                            onClick = { onTurnOnFor(seconds) },
                            enabled = enabled,
                            label = { Text(spanText(spanOf(seconds.toDouble()))) },
                        )
                    }
                }
            }

            Setting(stringResource(R.string.limit_title), stringResource(R.string.limit_note)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = relay.maxOnSeconds == null,
                        onClick = { onLimit(null) },
                        enabled = enabled,
                        label = { Text(stringResource(R.string.limit_none)) },
                    )
                    LIMIT_CHOICES.forEach { seconds ->
                        FilterChip(
                            selected = relay.maxOnSeconds == seconds,
                            onClick = { onLimit(seconds) },
                            enabled = enabled,
                            label = { Text(spanText(spanOf(seconds.toDouble()))) },
                        )
                    }
                }
            }

            val automatic = relay.automatic
            if (automatic != null || rules.isNotEmpty()) HorizontalDivider()
            if (automatic != null) {
                Row(
                    Modifier.toggleable(value = automatic, enabled = enabled, role = Role.Switch, onValueChange = onAutomatic),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.automation_title), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.automation_note),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = automatic, onCheckedChange = null, enabled = enabled)
                }
            }
            if (rules.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.relay_rules_title), style = MaterialTheme.typography.titleSmall)
                    rules.forEach { RuleItem(it, relayNames, sensorNames) }
                }
            }
        }
    }
}

@Composable
private fun Setting(
    title: String,
    note: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
