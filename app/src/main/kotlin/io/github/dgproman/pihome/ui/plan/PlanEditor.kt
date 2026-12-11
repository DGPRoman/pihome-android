package io.github.dgproman.pihome.ui.plan

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.hub.PlanPlace
import io.github.dgproman.pihome.plan.DraftArea
import io.github.dgproman.pihome.plan.Hit
import io.github.dgproman.pihome.plan.MAX_AREAS
import io.github.dgproman.pihome.plan.PlaceKey
import io.github.dgproman.pihome.plan.PlanDraft
import io.github.dgproman.pihome.plan.Point
import io.github.dgproman.pihome.plan.fit
import io.github.dgproman.pihome.plan.hitTest
import io.github.dgproman.pihome.plan.key
import io.github.dgproman.pihome.plan.placeCenter
import io.github.dgproman.pihome.plan.snap
import kotlin.math.roundToInt

/** A change to the draft, made as one step to undo. */
internal typealias Edit = ((PlanDraft) -> PlanDraft) -> Unit

/**
 * The plan being drawn, as large as fits in the space given, in its middle.
 *
 * One gesture handler for the whole of it: a tap chooses an area or a relay or
 * sensor, dragging an area moves it, and dragging the chosen one's corner
 * resizes it, all a whole cell at a time, and kept only when the finger lifts.
 * A relay or sensor dragged goes to the middle of a cell, or off the plan when
 * let go outside it. Nothing on it is a control of its own, so nothing on it
 * gets in the way of a drag; a screen reader has a node for each area instead,
 * with the same moves as actions.
 */
@Composable
internal fun EditorCanvas(
    draft: PlanDraft,
    selection: Int?,
    chosenPlace: PlaceKey?,
    names: Map<PlaceKey, String>,
    enabled: Boolean,
    onSelect: (Int?) -> Unit,
    onSelectPlace: (PlaceKey?) -> Unit,
    onEdit: Edit,
    drop: PlanDrop,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val handlePx = with(density) { HANDLE.toPx() }
    val radiusPx = with(density) { CIRCLE.toPx() / 2 }
    val colors = MaterialTheme.colorScheme
    // Read when a gesture needs them, so the gesture handler never starts over for a change.
    val current by rememberUpdatedState(draft)
    val chosen by rememberUpdatedState(selection)
    val active by rememberUpdatedState(enabled)
    val select by rememberUpdatedState(onSelect)
    val selectPlace by rememberUpdatedState(onSelectPlace)
    val edit by rememberUpdatedState(onEdit)
    var preview by remember { mutableStateOf<DraftArea?>(null) }
    // The relay or sensor being dragged, and where it would go, in the plan's pixels.
    var moving by remember { mutableStateOf<Pair<PlaceKey, Offset>?>(null) }

    BoxWithConstraints(modifier, contentAlignment = AbsoluteAlignment.TopLeft) {
        val maxW = constraints.maxWidth.toFloat()
        val maxH = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else maxW
        val cell = fit(draft.columns, draft.rows, maxW, maxH)
        val planW = cell * draft.columns
        val planH = cell * draft.rows
        val planOffset = Offset(((maxW - planW) / 2).coerceAtLeast(0f), ((maxH - planH) / 2).coerceAtLeast(0f))
        val areas = draft.areas.map { area -> preview?.takeIf { it.key == area.key } ?: area }
        SideEffect { drop.plan = Rect(planOffset, Size(planW, planH)) }

        Box(
            Modifier.fillMaxSize().onGloballyPositioned { drop.canvas = it }.pointerInput(cell, planOffset) {
                if (!(cell > 0f)) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!active) return@awaitEachGesture
                    val start = current
                    val at = down.position - planOffset
                    val w = cell * start.columns
                    val h = cell * start.rows
                    val markers = start.places.filter { it.isMarker() }.associate { it.key to placeCenter(it.x, it.y, w, h) }
                    val hit = hitTest(start.areas, chosen, Point(at.x, at.y), cell, handlePx, markers, radiusPx)
                    val crossed = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    if (crossed == null) {
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        if (up != null && !up.pressed && !up.isConsumed) {
                            when (hit) {
                                is Hit.Area -> {
                                    select(hit.key)
                                }

                                is Hit.Place -> {
                                    selectPlace(hit.key)
                                }

                                is Hit.Handle -> {}

                                Hit.Nothing -> {
                                    select(null)
                                }
                            }
                        }
                        return@awaitEachGesture
                    }
                    if (hit is Hit.Place) {
                        val from = markers.getValue(hit.key)

                        // In the middle of the cell it would go to, or under the finger when off the plan.
                        fun spot(to: Offset): Offset {
                            val p = Offset(from.x, from.y) + (to - down.position)
                            if (p.x !in 0f..w || p.y !in 0f..h) return p
                            val x = (p.x / cell).toInt().coerceIn(0, start.columns - 1)
                            val y = (p.y / cell).toInt().coerceIn(0, start.rows - 1)
                            return Offset((x + 0.5f) * cell, (y + 0.5f) * cell)
                        }
                        var last = crossed.position
                        moving = hit.key to spot(last)
                        val lifted =
                            drag(crossed.id) { change ->
                                last = change.position
                                moving = hit.key to spot(last)
                                change.consume()
                            }
                        val end = spot(last)
                        moving = null
                        if (lifted) {
                            if (end.x in 0f..w && end.y in 0f..h) {
                                edit { it.place(hit.key, (end.x / w).toDouble(), (end.y / h).toDouble()) }
                                selectPlace(hit.key)
                            } else {
                                edit { it.unplace(hit.key) }
                                select(null)
                            }
                        }
                        return@awaitEachGesture
                    }
                    val (key, resize) =
                        when (hit) {
                            is Hit.Handle -> hit.key to true
                            is Hit.Area -> hit.key to false
                            is Hit.Place, Hit.Nothing -> return@awaitEachGesture
                        }
                    val from = start.area(key) ?: return@awaitEachGesture

                    fun shaped(to: Offset): DraftArea? {
                        val dx = snap(to.x - down.position.x, cell)
                        val dy = snap(to.y - down.position.y, cell)
                        val next =
                            if (resize) {
                                start.resizeArea(key, from.width + dx, from.height + dy)
                            } else {
                                start.moveArea(
                                    key,
                                    from.x + dx,
                                    from.y + dy,
                                )
                            }
                        return next.area(key)
                    }
                    var last = crossed.position
                    preview = shaped(last)
                    val lifted =
                        drag(crossed.id) { change ->
                            last = change.position
                            preview = shaped(last)
                            change.consume()
                        }
                    val final = shaped(last)
                    preview = null
                    if (lifted && final != null) {
                        edit { if (resize) it.resizeArea(key, final.width, final.height) else it.moveArea(key, final.x, final.y) }
                        select(key)
                    }
                }
            },
        ) {
            val planWdp = with(density) { planW.toDp() }
            val planHdp = with(density) { planH.toDp() }
            val fills = areas.map { areaFill(it.kind) }
            Box(
                contentAlignment = AbsoluteAlignment.TopLeft,
                modifier =
                    Modifier
                        .absoluteOffset { IntOffset(planOffset.x.roundToInt(), planOffset.y.roundToInt()) }
                        .size(planWdp, planHdp)
                        .drawBehind {
                            drawRect(colors.surfaceContainerLow)
                            areas.forEachIndexed { i, area -> drawRect(fills[i], area.topLeft(cell), area.size(cell)) }
                            areas.forEach { area ->
                                drawRect(colors.outlineVariant, area.topLeft(cell), area.size(cell), style = Stroke(1.dp.toPx()))
                            }
                            drawRect(colors.outline, style = Stroke(1.dp.toPx()))
                            // Places of a kind this app does not know are only shown, dimmed.
                            draft.places.filterNot { it.isMarker() }.forEach { place ->
                                val center = placeCenter(place.x, place.y, size.width, size.height)
                                drawCircle(colors.onSurface.copy(alpha = DIM), PLACE_DOT.toPx(), Offset(center.x, center.y))
                            }
                            areas.find { it.key == selection }?.let { area ->
                                drawRect(colors.primary, area.topLeft(cell), area.size(cell), style = Stroke(3.dp.toPx()))
                                val corner = Offset((area.x + area.width) * cell, (area.y + area.height) * cell)
                                drawCircle(colors.primary, minOf(HANDLE_DOT.toPx(), cell / 2), corner)
                            }
                        },
            ) {
                areas.forEach { area -> key(area.key) { AreaNode(area, cell, area.key == selection, enabled, onSelect, onEdit) } }
                draft.places.filter { it.isMarker() }.forEach { place ->
                    val dragged = moving?.takeIf { it.first == place.key }?.second
                    val center = dragged?.let { Point(it.x, it.y) } ?: placeCenter(place.x, place.y, planW, planH)
                    val off = dragged != null && (dragged.x !in 0f..planW || dragged.y !in 0f..planH)
                    key(place.key) {
                        PlaceNode(
                            place = place,
                            name = names[place.key] ?: place.id,
                            center = center,
                            labelAbove = center.y > planH * BOTTOM,
                            selected = place.key == chosenPlace,
                            faded = off,
                            enabled = enabled,
                            onSelect = onSelectPlace,
                            onEdit = onEdit,
                        )
                    }
                }
            }
        }
    }
}

/** An area's name, drawn, and the node a screen reader finds it by. */
@Composable
private fun AreaNode(
    area: DraftArea,
    cell: Float,
    selected: Boolean,
    enabled: Boolean,
    onSelect: (Int?) -> Unit,
    onEdit: Edit,
) {
    val density = LocalDensity.current
    val description = stringResource(R.string.plan_area_description, area.label, stringResource(kindName(area.kind)))
    val actions =
        if (enabled) {
            changes(area.key).map { (words, change) ->
                CustomAccessibilityAction(stringResource(words)) {
                    onEdit(change)
                    true
                }
            }
        } else {
            emptyList()
        }
    Box(
        Modifier
            .absoluteOffset { IntOffset((area.x * cell).roundToInt(), (area.y * cell).roundToInt()) }
            .size(with(density) { (area.width * cell).toDp() }, with(density) { (area.height * cell).toDp() })
            .semantics {
                contentDescription = description
                this.selected = selected
                onClick {
                    onSelect(area.key)
                    true
                }
                customActions = actions
            }.padding(4.dp),
    ) {
        Text(
            area.label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** A relay or sensor, drawn, and the node a screen reader finds it by. */
@Composable
private fun PlaceNode(
    place: PlanPlace,
    name: String,
    center: Point,
    labelAbove: Boolean,
    selected: Boolean,
    faded: Boolean,
    enabled: Boolean,
    onSelect: (PlaceKey?) -> Unit,
    onEdit: Edit,
) {
    val colors = MaterialTheme.colorScheme
    val actions =
        if (enabled) {
            placeChanges(place.key).map { (words, change) ->
                CustomAccessibilityAction(stringResource(words)) {
                    onEdit(change)
                    true
                }
            }
        } else {
            emptyList()
        }
    MarkerLayout(
        label = name,
        lines = emptyList(),
        labelAbove = labelAbove,
        modifier =
            Modifier
                .circleAt(center, labelAbove)
                .alpha(if (faded) DIM else 1f)
                .clearAndSetSemantics {
                    contentDescription = name
                    this.selected = selected
                    onClick {
                        onSelect(place.key)
                        true
                    }
                    customActions = actions
                },
    ) {
        Box(
            Modifier
                .size(CIRCLE)
                .clip(CircleShape)
                .background(if (place.kind == PlanPlace.RELAY) colors.surfaceContainer else colors.secondaryContainer)
                .border(if (selected) 3.dp else 1.dp, if (selected) colors.primary else colors.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (place.kind == PlanPlace.RELAY) {
                Icon(painterResource(R.drawable.ic_bulb), null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
            }
        }
    }
}

/** A relay or a sensor, which this editor moves; any other place it keeps as it is. */
private fun PlanPlace.isMarker() = kind == PlanPlace.RELAY || kind == PlanPlace.SENSOR

/** What the buttons and a screen reader's actions do to a relay or sensor on the plan. */
private fun placeChanges(key: PlaceKey): List<Pair<Int, (PlanDraft) -> PlanDraft>> =
    listOf(
        R.string.plan_move_left to { d: PlanDraft -> d.nudgePlace(key, -1, 0) },
        R.string.plan_move_right to { d: PlanDraft -> d.nudgePlace(key, 1, 0) },
        R.string.plan_move_up to { d: PlanDraft -> d.nudgePlace(key, 0, -1) },
        R.string.plan_move_down to { d: PlanDraft -> d.nudgePlace(key, 0, 1) },
        R.string.plan_unplace to { d: PlanDraft -> d.unplace(key) },
    )

/** What the buttons and a screen reader's actions do to an area, and what they are called. */
private fun changes(key: Int): List<Pair<Int, (PlanDraft) -> PlanDraft>> =
    listOf(
        R.string.plan_move_left to { d: PlanDraft -> d.nudge(key, -1, 0) },
        R.string.plan_move_right to { d: PlanDraft -> d.nudge(key, 1, 0) },
        R.string.plan_move_up to { d: PlanDraft -> d.nudge(key, 0, -1) },
        R.string.plan_move_down to { d: PlanDraft -> d.nudge(key, 0, 1) },
        R.string.plan_wider to { d: PlanDraft -> d.grow(key, 1, 0) },
        R.string.plan_narrower to { d: PlanDraft -> d.grow(key, -1, 0) },
        R.string.plan_taller to { d: PlanDraft -> d.grow(key, 0, 1) },
        R.string.plan_shorter to { d: PlanDraft -> d.grow(key, 0, -1) },
    )

private fun PlanDraft.grow(
    key: Int,
    dw: Int,
    dh: Int,
): PlanDraft = area(key)?.let { resizeArea(key, it.width + dw, it.height + dh) } ?: this

/**
 * Under the plan or beside it: what went wrong with saving, and what can be
 * done to the chosen area or relay or sensor without dragging, then a new
 * area, then the [tray].
 */
@Composable
internal fun EditorPanel(
    draft: PlanDraft,
    selection: Int?,
    chosenPlace: PlaceKey?,
    names: Map<PlaceKey, String>,
    enabled: Boolean,
    problem: (@Composable () -> Unit)?,
    onEdit: Edit,
    onRename: (Int) -> Unit,
    onAdd: () -> Unit,
    tray: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        problem?.invoke()
        chosenPlace?.let(draft::place)?.let { place ->
            Text(
                names[place.key] ?: place.id,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Moves(placeChanges(place.key), enabled, onEdit)
            TextButton(onClick = { onEdit(placeChanges(place.key).last().second) }, enabled = enabled) {
                Text(stringResource(R.string.plan_unplace))
            }
        }
        val area = selection?.let { draft.area(it) }
        if (area != null) {
            Text(
                stringResource(R.string.plan_area_description, area.label, stringResource(kindName(area.kind))),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            val moves = changes(area.key)
            Moves(moves, enabled, onEdit)
            Text(stringResource(R.string.plan_resize), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                moves.drop(4).forEach { (words, change) -> ChangeButton(words, enabled) { onEdit(change) } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onRename(area.key) }, enabled = enabled) { Text(stringResource(R.string.plan_rename)) }
                // Not asked about first: undo brings it back.
                TextButton(onClick = { onEdit { it.deleteArea(area.key) } }, enabled = enabled) {
                    Text(stringResource(R.string.plan_delete_area), color = MaterialTheme.colorScheme.error)
                }
            }
        }
        Button(onClick = onAdd, enabled = enabled && draft.areas.size < MAX_AREAS, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.plan_add_area))
        }
        tray()
    }
}

/** The first four of [moves], one cell left, right, up and down, as chevrons. */
@Composable
private fun Moves(
    moves: List<Pair<Int, (PlanDraft) -> PlanDraft>>,
    enabled: Boolean,
    onEdit: Edit,
) {
    FlowRow {
        // Left, up, down, right, as the chevron points.
        listOf(0 to 180f, 2 to 270f, 3 to 90f, 1 to 0f).forEach { (i, turn) ->
            val (words, change) = moves[i]
            IconButton(onClick = { onEdit(change) }, enabled = enabled) {
                Icon(painterResource(R.drawable.ic_chevron), stringResource(words), Modifier.rotate(turn))
            }
        }
    }
}

@Composable
private fun ChangeButton(
    @StringRes words: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick = onClick, enabled = enabled) { Text(stringResource(words)) }
}

private fun DraftArea.topLeft(cell: Float) = Offset(x * cell, y * cell)

private fun DraftArea.size(cell: Float) = Size(width * cell, height * cell)

/** How far from the chosen area's corner a finger takes the corner, at most; half a cell on a small plan. */
private val HANDLE = 24.dp
private val HANDLE_DOT = 8.dp
private val PLACE_DOT = 4.dp
private const val DIM = 0.38f
