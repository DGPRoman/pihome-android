package io.github.dgproman.pihome.ui.house

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.house.AllOff
import io.github.dgproman.pihome.house.Control
import io.github.dgproman.pihome.house.RelayRow
import io.github.dgproman.pihome.hub.AutomationRule
import io.github.dgproman.pihome.hub.HubErrorKind
import io.github.dgproman.pihome.hub.Relay
import io.github.dgproman.pihome.ui.connect.messageFor
import java.time.Instant
import java.time.ZoneId

/** "All off", beside the relays' heading. Only live while something is on. */
@Composable
fun AllOffButton(
    rows: List<RelayRow>?,
    allOff: AllOff,
    mayChange: Boolean,
    onAllOff: () -> Unit,
) {
    if (rows == null) return
    OutlinedButton(
        onClick = onAllOff,
        enabled = mayChange && !allOff.pending && rows.any { it.relay.on },
    ) {
        Text(stringResource(R.string.all_off))
    }
}

/**
 * The relays, each a switch. Holding one opens its settings: a timer, a limit,
 * its automation and the rules that switch it.
 */
@Composable
fun RelayList(
    rows: List<RelayRow>,
    allOff: AllOff,
    mayChange: Boolean,
    zone: ZoneId,
    onSet: (String, Boolean) -> Unit,
    onAutomatic: (String, Boolean) -> Unit,
    onTurnOnFor: (String, Int) -> Unit = { _, _ -> },
    onLimit: (String, Int?) -> Unit = { _, _ -> },
    rules: List<AutomationRule> = emptyList(),
    sensorNames: Map<String, String> = emptyMap(),
) {
    // The relay whose automation is about to be turned off, while that is being asked.
    var confirming by rememberSaveable { mutableStateOf<String?>(null) }
    // The relay whose settings are open.
    var settings by rememberSaveable { mutableStateOf<String?>(null) }
    // Shown rather than hidden: a switch that is missing says the house cannot be
    // switched from here at all, one that is there and says why says whom to ask.
    if (!mayChange) Note(stringResource(R.string.read_only))
    val failure = allOff.failure
    if (failure != null) {
        Problem(stringResource(if (allOff.unconfirmed) R.string.all_off_unconfirmed else writeMessageFor(failure)))
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            RelaySwitch(
                row = row,
                mayChange = mayChange,
                zone = zone,
                onSet = { on -> onSet(row.relay.id, on) },
                onSettings = { settings = row.relay.id },
            )
        }
    }

    settings?.let { id ->
        val row = rows.find { it.relay.id == id }
        if (row == null) {
            settings = null
            return@let
        }
        RelaySettings(
            row = row,
            zone = zone,
            rules = rules.filter { it.action.relay == id },
            relayNames = rows.associate { it.relay.id to it.relay.label },
            sensorNames = sensorNames,
            onTurnOnFor = { seconds -> onTurnOnFor(id, seconds) },
            onLimit = { seconds -> onLimit(id, seconds) },
            // Back on at once: it switches nothing. Off is asked first, because the light goes off with it.
            onAutomatic = { automatic -> if (automatic) onAutomatic(id, true) else confirming = id },
            onDismiss = { settings = null },
        )
    }

    confirming?.let { id ->
        val label = rows.find { it.relay.id == id }?.relay?.label ?: id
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

/** When something will switch this relay off, if it is on: the soonest of a timer, a limit and a rule. */
internal fun offAt(relay: Relay): Instant? =
    if (!relay.on) null else listOfNotNull(relay.timerEndsAt, relay.limitEndsAt, relay.holdExpiresAt).minOrNull()

/** The line under a relay's name. */
@Composable
internal fun relayStatus(
    row: RelayRow,
    zone: ZoneId,
): String {
    val relay = row.relay
    val off = offAt(relay)
    val hold = relay.holdExpiresAt
    val state =
        when {
            row.unconfirmed && relay.on -> stringResource(R.string.relay_on_unsure)
            row.unconfirmed -> stringResource(R.string.relay_off_unsure)
            off != null -> stringResource(R.string.relay_hold_off, timeOfDay(off, zone))
            !relay.on && hold != null -> stringResource(R.string.relay_hold_on, timeOfDay(hold, zone))
            relay.on -> stringResource(R.string.relay_on)
            else -> stringResource(R.string.relay_off)
        }
    return if (relay.automatic == false) stringResource(R.string.relay_status_manual, state) else state
}

/**
 * One relay as a card that is its own switch: tap anywhere on it. Lit while on.
 * Held, it opens the relay's settings.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RelaySwitch(
    row: RelayRow,
    mayChange: Boolean,
    zone: ZoneId,
    onSet: (Boolean) -> Unit,
    onSettings: () -> Unit,
) {
    val relay = row.relay
    val spoken = stringResource(if (relay.on) R.string.relay_probably_on else R.string.relay_probably_off)
    val enabled = mayChange && !row.pending
    val colors = MaterialTheme.colorScheme
    Surface(
        color = if (relay.on) colors.primaryContainer else colors.surfaceContainer,
        contentColor = if (relay.on) colors.onPrimaryContainer else colors.onSurface,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 72.dp)
                    // The card is the switch, so it is a big target and one thing to a
                    // screen reader: its name, its state, and that it is a switch.
                    .combinedClickable(
                        enabled = enabled,
                        role = Role.Switch,
                        onLongClickLabel = stringResource(R.string.relay_settings),
                        onLongClick = onSettings,
                        onClick = { onSet(!relay.on) },
                    ).semantics {
                        toggleableState = ToggleableState(relay.on)
                        // Only while in doubt. Otherwise the system says on or off in its own words.
                        if (row.unconfirmed) stateDescription = spoken
                    }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Bulb(on = relay.on)
                Column(Modifier.weight(1f)) {
                    Text(relay.label, style = MaterialTheme.typography.titleMedium)
                    Text(
                        relayStatus(row, zone),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (relay.on) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    )
                }
            }
            val problem = problemOf(row)
            if (problem != null) {
                Column(Modifier.padding(start = 16.dp, bottom = 12.dp)) { Problem(stringResource(problem)) }
            }
        }
    }
}

/** What the last press on a relay left to say, if anything. */
@StringRes
internal fun problemOf(row: RelayRow): Int? {
    val failure = row.failure
    return when {
        row.unconfirmed && row.pressed == Control.AUTOMATION -> R.string.automation_unconfirmed
        row.unconfirmed && row.pressed == Control.LIMIT -> R.string.limit_unconfirmed
        row.unconfirmed -> R.string.relay_unconfirmed
        failure != null -> writeMessageFor(failure)
        else -> null
    }
}

/** The light's state at a glance: a bulb, filled in while on. */
@Composable
private fun Bulb(on: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = if (on) colors.primary else colors.surfaceContainerHighest,
        contentColor = if (on) colors.onPrimary else colors.onSurfaceVariant,
        modifier = Modifier.size(40.dp),
    ) {
        Icon(painterResource(R.drawable.ic_bulb), contentDescription = null, modifier = Modifier.padding(8.dp))
    }
}

/** What to say when a press was refused this way. */
@StringRes
internal fun writeMessageFor(kind: HubErrorKind): Int = if (kind == HubErrorKind.FORBIDDEN) R.string.relay_forbidden else messageFor(kind)
