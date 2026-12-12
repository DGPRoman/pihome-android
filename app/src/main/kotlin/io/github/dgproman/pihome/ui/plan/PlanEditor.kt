package io.github.dgproman.pihome.ui.plan

import androidx.annotation.StringRes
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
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
import io.github.dgproman.pihome.plan.DraftArea
import io.github.dgproman.pihome.plan.Hit
import io.github.dgproman.pihome.plan.MAX_AREAS
import io.github.dgproman.pihome.plan.PlanDraft
import io.github.dgproman.pihome.plan.Point
import io.github.dgproman.pihome.plan.fit
import io.github.dgproman.pihome.plan.hitTest
import io.github.dgproman.pihome.plan.placeCenter
import io.github.dgproman.pihome.plan.snap
import kotlin.math.roundToInt

/** A change to the draft, made as one step to undo. */
internal typealias Edit = ((PlanDraft) -> PlanDraft) -> Unit

/**
 * The plan being drawn, as large as fits in the space given, in its middle.
 *
 * One gesture handler for the whole of it: a tap chooses an area, dragging an
 * area moves it, and dragging the chosen one's corner resizes it, all a whole
 * cell at a time, and kept only when the finger lifts. Nothing on it is a
 * control of its own, so nothing on it gets in the way of a drag; a screen
 * reader has a node for each area instead, with the same moves as actions.
 */
@Composable
internal fun EditorCanvas(
    draft: PlanDraft,
    selection: Int?,
    enabled: Boolean,
    onSelect: (Int?) -> Unit,
    onEdit: Edit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val handlePx = with(density) { HANDLE.toPx() }
    val colors = MaterialTheme.colorScheme
    // Read when a gesture needs them, so the gesture handler never starts over for a change.
    val current by rememberUpdatedState(draft)
    val chosen by rememberUpdatedState(selection)
    val active by rememberUpdatedState(enabled)
    val select by rememberUpdatedState(onSelect)
    val edit by rememberUpdatedState(onEdit)
    var preview by remember { mutableStateOf<DraftArea?>(null) }

    BoxWithConstraints(modifier, contentAlignment = AbsoluteAlignment.TopLeft) {
        val maxW = constraints.maxWidth.toFloat()
        val maxH = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else maxW
        val cell = fit(draft.columns, draft.rows, maxW, maxH)
        val planW = cell * draft.columns
        val planH = cell * draft.rows
        val planOffset = Offset(((maxW - planW) / 2).coerceAtLeast(0f), ((maxH - planH) / 2).coerceAtLeast(0f))
        val areas = draft.areas.map { area -> preview?.takeIf { it.key == area.key } ?: area }

        Box(
            Modifier.fillMaxSize().pointerInput(cell, planOffset) {
                if (!(cell > 0f)) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!active) return@awaitEachGesture
                    val start = current
                    val at = down.position - planOffset
                    val hit = hitTest(start.areas, chosen, Point(at.x, at.y), cell, handlePx)
                    val crossed = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    if (crossed == null) {
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        if (up != null && !up.pressed && !up.isConsumed) {
                            when (hit) {
                                is Hit.Area -> {
                                    select(hit.key)
                                }

                                is Hit.Handle -> {}

                                Hit.Nothing -> {
                                    select(null)
                                }
                            }
                        }
                        return@awaitEachGesture
                    }
                    val (key, resize) =
                        when (hit) {
                            is Hit.Handle -> hit.key to true
                            is Hit.Area -> hit.key to false
                            Hit.Nothing -> return@awaitEachGesture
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
                        // Places are only shown, dimmed: they are not moved here.
                        draft.places.forEach { place ->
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
 * done to the chosen area without dragging, then a new area.
 */
@Composable
internal fun EditorPanel(
    draft: PlanDraft,
    selection: Int?,
    enabled: Boolean,
    problem: (@Composable () -> Unit)?,
    onEdit: Edit,
    onRename: (Int) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        problem?.invoke()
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
            FlowRow {
                // Left, up, down, right, as the chevron points.
                listOf(0 to 180f, 2 to 270f, 3 to 90f, 1 to 0f).forEach { (i, turn) ->
                    val (words, change) = moves[i]
                    IconButton(onClick = { onEdit(change) }, enabled = enabled) {
                        Icon(painterResource(R.drawable.ic_chevron), stringResource(words), Modifier.rotate(turn))
                    }
                }
            }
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
