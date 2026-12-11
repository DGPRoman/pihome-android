package io.github.dgproman.pihome.ui.plan

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.house.House
import io.github.dgproman.pihome.hub.HousePlan
import io.github.dgproman.pihome.hub.PlanArea
import io.github.dgproman.pihome.plan.Marker
import io.github.dgproman.pihome.plan.fitWidth
import io.github.dgproman.pihome.plan.labelGroups
import io.github.dgproman.pihome.plan.markersOf
import io.github.dgproman.pihome.plan.placeCenter
import io.github.dgproman.pihome.plan.resolveOverlaps
import io.github.dgproman.pihome.plan.unplaced
import io.github.dgproman.pihome.ui.house.AllOffButton
import io.github.dgproman.pihome.ui.house.HouseSection
import io.github.dgproman.pihome.ui.house.Note
import io.github.dgproman.pihome.ui.house.Problem
import io.github.dgproman.pihome.ui.house.RelayCards
import io.github.dgproman.pihome.ui.house.RelayNotes
import io.github.dgproman.pihome.ui.house.SensorItem
import io.github.dgproman.pihome.ui.house.problemOf
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * The relays and sensors on the house plan, and under it whatever the plan
 * does not place, so the plan never offers less than the list.
 */
@Composable
internal fun PlanBody(
    house: House,
    mayChange: Boolean,
    zone: ZoneId,
    onSet: (String, Boolean) -> Unit,
    onAllOff: () -> Unit,
    onRetry: () -> Unit,
    onSettings: (String) -> Unit,
    /** Open the editor, for one who may change the house. */
    onDraw: (() -> Unit)? = null,
) {
    val rows = house.relays.data.orEmpty()
    val sensors = house.sensors.data.orEmpty()
    val asOf = house.sensors.asOf ?: Instant.EPOCH
    HouseSection(
        title = stringResource(R.string.plan_title),
        section = house.plan,
        loading = R.string.plan_loading,
        empty = R.string.plan_empty,
        isEmpty = { onDraw == null && it.isEmpty() },
        onRetry = onRetry,
        action = { AllOffButton(house.relays.data, house.allOff, mayChange, onAllOff) },
    ) { plan ->
        if (onDraw != null && plan.isEmpty()) {
            Note(stringResource(R.string.plan_empty))
            Button(onClick = onDraw) { Text(stringResource(R.string.plan_draw)) }
            return@HouseSection
        }
        val markers = markersOf(plan, rows, sensors)
        RelayNotes(house.allOff, mayChange)
        // The plan has no room for why a press failed, so it is said above it.
        markers.filterIsInstance<Marker.ForRelay>().forEach { marker ->
            val problem = problemOf(marker.row) ?: return@forEach
            Problem(stringResource(R.string.tile_label_with_state, marker.row.relay.label, stringResource(problem)))
        }
        PlanCanvas(plan, markers, asOf, mayChange, zone, onSet, onSettings)
    }

    val plan = house.plan.data ?: return
    val left = unplaced(plan, rows, sensors)
    val sensorsRead = house.sensors.data != null && house.sensors.failure == null
    if (house.relays.data == null || !sensorsRead || left.relays.isNotEmpty() || left.sensors.isNotEmpty()) {
        HouseSection(
            title = stringResource(R.string.plan_not_on_plan),
            // A failed read of the sensors is said here, as their markers just go missing.
            section = house.relays.copy(failure = house.relays.failure ?: house.sensors.failure),
            loading = R.string.relays_loading,
            empty = R.string.relays_empty,
            isEmpty = { false },
            onRetry = onRetry,
        ) {
            RelayCards(left.relays, mayChange, zone, onSet, onSettings)
            if (house.sensors.loading) Note(stringResource(R.string.sensors_loading))
            left.sensors.forEach { SensorItem(it, asOf) }
        }
    }
}

/**
 * The plan as wide as the screen: areas filled, then outlined, then their
 * labels, then the markers. Laid out from the top left whatever the layout
 * direction, as a picture of the house is not mirrored.
 */
@Composable
private fun PlanCanvas(
    plan: HousePlan,
    markers: List<Marker>,
    asOf: Instant,
    mayChange: Boolean,
    zone: ZoneId,
    onSet: (String, Boolean) -> Unit,
    onSettings: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fills = plan.areas.map { areaFill(it.kind) }
    val outline = colors.outlineVariant
    BoxWithConstraints(
        Modifier.fillMaxWidth().aspectRatio(plan.columns.coerceAtLeast(1).toFloat() / plan.rows.coerceAtLeast(1)),
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val cell = fitWidth(plan.columns, plan.rows, widthPx)
        Box(
            Modifier.matchParentSize().drawBehind {
                plan.areas.forEachIndexed { i, area -> drawRect(fills[i], area.topLeft(cell), area.size(cell)) }
                plan.areas.forEach { area -> drawRect(outline, area.topLeft(cell), area.size(cell), style = Stroke(1.dp.toPx())) }
            },
        )

        val labelled = remember(plan.areas) { labelGroups(plan.areas) }
        plan.areas.forEachIndexed { i, area -> if (i in labelled) AreaLabel(area, cell) }

        val apart = with(LocalDensity.current) { TARGET.toPx() }
        val spots = markers.map { Triple(it.key, it.x, it.y) }
        val centers =
            remember(spots, widthPx, heightPx, apart) {
                resolveOverlaps(spots.associate { (k, x, y) -> k to placeCenter(x, y, widthPx, heightPx) }, apart, widthPx, heightPx)
            }
        markers.forEach { marker ->
            val center = centers[marker.key] ?: return@forEach
            // Near the bottom, the name goes over the circle, to stay on the plan.
            val labelAbove = marker.y > BOTTOM
            key(marker.key) {
                when (marker) {
                    is Marker.ForRelay -> {
                        val id = marker.row.relay.id
                        RelayMarker(
                            row = marker.row,
                            mayChange = mayChange,
                            zone = zone,
                            labelAbove = labelAbove,
                            onSet = { on -> onSet(id, on) },
                            onSettings = { onSettings(id) },
                            modifier = Modifier.circleAt(center, labelAbove),
                        )
                    }

                    is Marker.ForSensor -> {
                        SensorMarker(marker.sensor, asOf, labelAbove, Modifier.circleAt(center, labelAbove))
                    }
                }
            }
        }
    }
}

/** An area's label on one line, or, where the area is too small to read it, only to a screen reader. */
@Composable
private fun AreaLabel(
    area: PlanArea,
    cell: Float,
) {
    val density = LocalDensity.current
    val width = with(density) { (area.width * cell).toDp() }
    val height = with(density) { (area.height * cell).toDp() }
    val readable = width >= MIN_LABEL && height >= MIN_LABEL
    Box(
        Modifier
            .absoluteOffset { IntOffset((area.x * cell).roundToInt(), (area.y * cell).roundToInt()) }
            .size(width, height)
            .then(if (readable) Modifier else Modifier.semantics { contentDescription = area.label })
            .padding(4.dp),
    ) {
        if (readable) {
            Text(area.label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun HousePlan.isEmpty() = areas.isEmpty() && places.isEmpty()

private fun PlanArea.topLeft(cell: Float) = Offset(x * cell, y * cell)

private fun PlanArea.size(cell: Float) = Size(width * cell, height * cell)

private val MIN_LABEL = 24.dp

/** Markers below this fraction of the plan's height carry their name above them. */
private const val BOTTOM = 0.85
