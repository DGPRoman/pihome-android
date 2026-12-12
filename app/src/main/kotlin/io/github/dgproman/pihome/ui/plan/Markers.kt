package io.github.dgproman.pihome.ui.plan

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.house.Freshness
import io.github.dgproman.pihome.house.RelayRow
import io.github.dgproman.pihome.house.freshnessOf
import io.github.dgproman.pihome.hub.Reading
import io.github.dgproman.pihome.hub.Sensor
import io.github.dgproman.pihome.plan.Point
import io.github.dgproman.pihome.ui.house.decimal
import io.github.dgproman.pihome.ui.house.relayStatus
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** Marks the pulse of new motion while it plays, for the tests to see. */
internal const val PULSE_TAG = "motion-pulse"

/**
 * One relay on the plan, which is its own switch: the circle and its name are
 * one target, at least 48dp. Held, it asks for the relay's settings.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RelayMarker(
    row: RelayRow,
    mayChange: Boolean,
    zone: ZoneId,
    labelAbove: Boolean,
    onSet: (Boolean) -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val relay = row.relay
    val colors = MaterialTheme.colorScheme
    // Said always, not only in doubt as on the card: the plan shows no status line.
    val status = relayStatus(row, zone)
    val border =
        when {
            row.failure != null || row.unconfirmed -> colors.error
            relay.on -> colors.primary
            else -> colors.outline
        }
    MarkerLayout(
        label = relay.label,
        lines = emptyList(),
        labelAbove = labelAbove,
        modifier =
            modifier
                .combinedClickable(
                    enabled = mayChange && !row.pending,
                    role = Role.Switch,
                    onLongClickLabel = stringResource(R.string.relay_settings),
                    onLongClick = onSettings,
                    onClick = { onSet(!relay.on) },
                ).semantics {
                    toggleableState = ToggleableState(relay.on)
                    stateDescription = status
                },
    ) {
        Box(
            Modifier
                .size(CIRCLE)
                .clip(CircleShape)
                .background(if (relay.on) colors.primaryContainer else colors.surfaceContainer)
                .border(2.dp, border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_bulb),
                contentDescription = null,
                tint = if (relay.on) colors.onPrimaryContainer else colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        if (row.pending) CircularProgressIndicator(Modifier.size(CIRCLE + 8.dp), strokeWidth = 2.dp)
    }
}

/**
 * One sensor on the plan: its value at a glance, and nothing to press.
 *
 * Grey only when every reading it reports is stale or has never come, since a
 * reading whose age cannot be told might be current. A ring while motion is
 * current, and a pulse when new motion arrives while the plan is open.
 */
@Composable
internal fun SensorMarker(
    sensor: Sensor,
    asOf: Instant,
    labelAbove: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val readings = listOf(sensor.motion, sensor.temperature, sensor.humidity).filter { it !is Reading.Unsupported }
    val grey = readings.all { it is Reading.Never || freshnessOf(it, sensor.staleAfterSeconds, asOf) == Freshness.STALE }
    val temperature = sensor.temperature
    val humidity = sensor.humidity
    val value =
        when {
            temperature is Reading.Value -> stringResource(R.string.temperature_value, decimal(temperature.value))
            humidity is Reading.Value -> stringResource(R.string.humidity_value, decimal(humidity.value))
            else -> null
        }
    val note =
        when {
            !grey -> null
            readings.all { it is Reading.Never } -> stringResource(R.string.never_reported)
            else -> stringResource(R.string.stale)
        }
    val motion = sensor.motion
    val moving = motion is Reading.Value && motion.value && freshnessOf(motion, sensor.staleAfterSeconds, asOf) != Freshness.STALE
    val movingWords =
        stringResource(R.string.tile_label_with_state, stringResource(R.string.motion), stringResource(R.string.motion_detected))

    val pulse = remember { Animatable(0f) }
    var pulsing by remember { mutableStateOf(false) }
    val seen = remember { Seen(sensor.lastMotionAt) }
    LaunchedEffect(sensor.lastMotionAt) {
        val at = sensor.lastMotionAt
        val window = sensor.staleAfterSeconds
        // Only motion that arrived while the plan was open, and is still news.
        val news = at != null && at != seen.at && window != null && Duration.between(at, asOf).toMillis() <= window * 1_000
        seen.at = at
        if (news) {
            pulsing = true
            try {
                pulse.snapTo(0f)
                pulse.animateTo(1f, tween(PULSE_MILLIS))
            } finally {
                pulsing = false
            }
        }
    }

    MarkerLayout(
        label = sensor.label,
        lines = listOfNotNull(value, note),
        labelAbove = labelAbove,
        grey = grey,
        modifier = modifier.semantics(mergeDescendants = true) { if (moving) stateDescription = movingWords },
    ) {
        if (pulsing) {
            val ring = colors.primary
            Box(
                Modifier.size(CIRCLE + 16.dp).testTag(PULSE_TAG).drawBehind {
                    val progress = pulse.value
                    drawCircle(
                        ring.copy(alpha = 1f - progress),
                        radius = size.minDimension / 2 * (0.6f + 0.4f * progress),
                        style = Stroke(2.dp.toPx()),
                    )
                },
            )
        }
        Box(
            Modifier
                .size(CIRCLE)
                .clip(CircleShape)
                .background(if (grey) colors.surfaceContainerHighest else colors.secondaryContainer)
                .border(if (moving) 3.dp else 1.dp, if (moving) colors.primary else colors.outline, CircleShape),
        )
    }
}

private class Seen(
    var at: Instant?,
)

/** A circle in a 48dp box, with a name and a line or two under it, or over it near the bottom of the plan. */
@Composable
internal fun MarkerLayout(
    label: String,
    lines: List<String>,
    labelAbove: Boolean,
    modifier: Modifier,
    grey: Boolean = false,
    circle: @Composable BoxScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val words: @Composable () -> Unit = {
        Column(
            Modifier.background(colors.surface.copy(alpha = 0.85f), MaterialTheme.shapes.extraSmall).padding(horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val color = if (grey) colors.onSurfaceVariant else Color.Unspecified
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = color)
            lines.forEach {
                Text(
                    it,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
    Column(modifier.widthIn(min = TARGET, max = 88.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (labelAbove) words()
        Box(Modifier.size(TARGET), contentAlignment = Alignment.Center, content = circle)
        if (!labelAbove) words()
    }
}

/**
 * Lays a marker out with its circle's centre on [center], whatever the layout
 * direction: the plan is a picture of the house, and is not mirrored.
 */
internal fun Modifier.circleAt(
    center: Point,
    labelAbove: Boolean,
): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val half = TARGET.roundToPx() / 2
        val circleY = if (labelAbove) placeable.height - half else half
        layout(placeable.width, placeable.height) {
            placeable.place((center.x - placeable.width / 2f).roundToInt(), (center.y - circleY).roundToInt())
        }
    }

internal val CIRCLE = 32.dp

/** Markers below this fraction of the plan's height carry their name above them. */
internal const val BOTTOM = 0.85

/** The smallest a marker is to a finger. Also the distance markers are kept apart on the view. */
internal val TARGET = 48.dp

private const val PULSE_MILLIS = 1_200
