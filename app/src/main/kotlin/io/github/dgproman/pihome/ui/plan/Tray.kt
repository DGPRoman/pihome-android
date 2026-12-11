package io.github.dgproman.pihome.ui.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.hub.PlanPlace
import io.github.dgproman.pihome.plan.Editor
import io.github.dgproman.pihome.plan.PlaceKey
import io.github.dgproman.pihome.ui.connect.messageFor
import io.github.dgproman.pihome.ui.house.Problem
import kotlin.math.roundToInt

/**
 * Where a chip dragged from the tray is drawn and let go: the layer over the
 * whole editor, and the plan within its canvas.
 */
@Stable
internal class PlanDrop {
    var overlay: LayoutCoordinates? = null
    var canvas: LayoutCoordinates? = null

    /** The plan, in the canvas's pixels. */
    var plan: Rect = Rect.Zero

    /** The chip being dragged, in the overlay's pixels. */
    var ghost: Ghost? by mutableStateOf(null)
}

internal data class Ghost(
    val label: String,
    val at: Offset,
)

/**
 * The relays and sensors not on the plan yet. Tapped, one goes near the middle
 * of the chosen area; held, it can be dragged onto the plan.
 */
@Composable
internal fun Tray(
    editing: Editor.Editing,
    enabled: Boolean,
    drop: PlanDrop,
    onPut: (PlaceKey) -> Unit,
    onDrop: (PlaceKey, Double, Double) -> Unit,
    onRetry: () -> Unit,
    onRemoveMissing: () -> Unit,
) {
    val devices = editing.devices
    val relays = editing.unplacedRelays
    val sensors = editing.unplacedSensors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.plan_tray_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        devices.failure?.let {
            Problem(stringResource(messageFor(it)))
            TextButton(onClick = onRetry, enabled = !devices.reading) { Text(stringResource(R.string.try_again)) }
        }
        if (relays.isNotEmpty() || sensors.isNotEmpty()) {
            Text(stringResource(R.string.plan_tray_hint), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                relays.forEach { relay ->
                    val key = PlaceKey(PlanPlace.RELAY, relay.id)
                    TrayChip(relay.label, relay = true, enabled, drop, { onPut(key) }) { fx, fy -> onDrop(key, fx, fy) }
                }
                sensors.forEach { sensor ->
                    val key = PlaceKey(PlanPlace.SENSOR, sensor.id)
                    TrayChip(sensor.label, relay = false, enabled, drop, { onPut(key) }) { fx, fy -> onDrop(key, fx, fy) }
                }
            }
        } else if (devices.complete) {
            Text(stringResource(R.string.plan_tray_empty), style = MaterialTheme.typography.bodyMedium)
        }
        val missing = editing.missing.size
        if (missing > 0) {
            Text(pluralStringResource(R.plurals.plan_missing, missing, missing), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onRemoveMissing, enabled = enabled) { Text(stringResource(R.string.plan_remove_missing)) }
        }
    }
}

@Composable
private fun TrayChip(
    label: String,
    relay: Boolean,
    enabled: Boolean,
    drop: PlanDrop,
    onPut: () -> Unit,
    onDrop: (Double, Double) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val dropped by rememberUpdatedState(onDrop)
    val chip = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Row(
        Modifier
            .heightIn(min = TARGET)
            .onGloballyPositioned { chip[0] = it }
            .clip(shape)
            .border(1.dp, colors.outline, shape)
            .clickable(enabled = enabled, onClick = onPut)
            // Inside the click, so a tap is still a tap, and a hold that drags is not one.
            .pointerInput(enabled, label) {
                if (!enabled) return@pointerInput
                var start = Offset.Zero
                var last = Offset.Zero
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        start = it
                        last = it
                        drop.ghost = ghostAt(drop, chip[0], label, it)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        last = change.position
                        drop.ghost = ghostAt(drop, chip[0], label, last)
                    },
                    onDragEnd = {
                        drop.ghost = null
                        val from = chip[0]
                        val canvas = drop.canvas
                        // A hold let go where it began puts nothing anywhere.
                        if ((last - start).getDistance() > viewConfiguration.touchSlop && from != null && canvas != null) {
                            val at = canvas.localPositionOf(from, last) - drop.plan.topLeft
                            val plan = drop.plan
                            if (plan.width > 0f && at.x in 0f..plan.width && at.y in 0f..plan.height) {
                                dropped((at.x / plan.width).toDouble(), (at.y / plan.height).toDouble())
                            }
                        }
                    },
                    onDragCancel = { drop.ghost = null },
                )
            }.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (relay) {
            Icon(painterResource(R.drawable.ic_bulb), contentDescription = null, modifier = Modifier.size(18.dp))
        } else {
            Box(
                Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(colors.secondaryContainer)
                    .border(1.dp, colors.outline, CircleShape),
            )
        }
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun ghostAt(
    drop: PlanDrop,
    chip: LayoutCoordinates?,
    label: String,
    at: Offset,
): Ghost? {
    val overlay = drop.overlay ?: return null
    if (chip == null || !chip.isAttached) return null
    return Ghost(label, overlay.localPositionOf(chip, at))
}

/** The chip being dragged, under the finger, over everything else. */
@Composable
internal fun GhostLayer(drop: PlanDrop) {
    val ghost = drop.ghost ?: return
    val colors = MaterialTheme.colorScheme
    Text(
        ghost.label,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    layout(placeable.width, placeable.height) {
                        placeable.place(
                            (ghost.at.x - placeable.width / 2f).roundToInt(),
                            (ghost.at.y - placeable.height / 2f).roundToInt(),
                        )
                    }
                }.widthIn(max = 160.dp)
                .background(colors.primaryContainer, MaterialTheme.shapes.small)
                .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}
