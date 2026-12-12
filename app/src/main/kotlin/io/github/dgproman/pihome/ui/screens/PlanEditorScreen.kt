package io.github.dgproman.pihome.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.hub.PlanPlace
import io.github.dgproman.pihome.plan.Editor
import io.github.dgproman.pihome.plan.PlaceKey
import io.github.dgproman.pihome.plan.PlanEditorViewModel
import io.github.dgproman.pihome.plan.SaveProblem
import io.github.dgproman.pihome.ui.Screen
import io.github.dgproman.pihome.ui.connect.messageFor
import io.github.dgproman.pihome.ui.house.Note
import io.github.dgproman.pihome.ui.house.Problem
import io.github.dgproman.pihome.ui.house.writeMessageFor
import io.github.dgproman.pihome.ui.plan.AreaDialog
import io.github.dgproman.pihome.ui.plan.EditorCanvas
import io.github.dgproman.pihome.ui.plan.EditorPanel
import io.github.dgproman.pihome.ui.plan.GhostLayer
import io.github.dgproman.pihome.ui.plan.PlanDrop
import io.github.dgproman.pihome.ui.plan.SizeDialog
import io.github.dgproman.pihome.ui.plan.Tray

/**
 * The house plan, drawn by hand. Leaving with changes asks first; saving
 * leaves, once the hub has the plan.
 */
@Composable
fun PlanEditorScreen(
    model: PlanEditorViewModel,
    onBack: () -> Unit,
) {
    val editor by model.state.collectAsStateWithLifecycle()
    val saved by model.saved.collectAsStateWithLifecycle()
    LaunchedEffect(saved) { if (saved) onBack() }

    val editing = editor as? Editor.Editing
    val dirty = editing?.draft?.dirty == true
    var discarding by rememberSaveable { mutableStateOf(false) }
    // The key of the area being named, or NEW for one being added.
    var naming by rememberSaveable { mutableStateOf<Int?>(null) }
    var sizing by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = dirty) { discarding = true }

    Screen(
        title = stringResource(R.string.plan_editor_title),
        onBack = { if (dirty) discarding = true else onBack() },
        scrolls = false,
        actions = {
            if (editing != null) {
                IconButton(onClick = model::undo, enabled = editing.history.canUndo && !editing.saving) {
                    Icon(painterResource(R.drawable.ic_undo), contentDescription = stringResource(R.string.plan_undo))
                }
                TextButton(onClick = model::save, enabled = editing.maySave) {
                    Text(stringResource(if (editing.saving) R.string.plan_saving else R.string.plan_save))
                }
                Box {
                    var open by remember { mutableStateOf(false) }
                    IconButton(onClick = { open = true }, enabled = !editing.saving) {
                        Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.plan_more))
                    }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.plan_size)) },
                            onClick = {
                                open = false
                                sizing = true
                            },
                        )
                    }
                }
            }
        },
    ) {
        when (val current = editor) {
            Editor.Loading -> {
                Note(stringResource(R.string.plan_loading))
            }

            is Editor.Failed -> {
                Problem(stringResource(messageFor(current.kind)))
                TextButton(onClick = model::load) { Text(stringResource(R.string.try_again)) }
            }

            Editor.Unsupported -> {
                Note(stringResource(R.string.plan_unsupported))
            }

            is Editor.Editing -> {
                Editing(current, model, onRename = { naming = it }, onAdd = { naming = NEW })
            }
        }
    }

    if (editing != null) {
        naming?.let { key ->
            val area = editing.draft.area(key)
            val close = { naming = null }
            if (key == NEW) {
                AreaDialog(
                    title = stringResource(R.string.plan_add_area),
                    kind = "room",
                    label = stringResource(R.string.area_room),
                    onDone = { kind, label ->
                        close()
                        model.addArea(kind, label)
                    },
                    onDismiss = close,
                )
            } else if (area != null) {
                AreaDialog(
                    title = stringResource(R.string.plan_rename),
                    kind = area.kind,
                    label = area.label,
                    onDone = { kind, label ->
                        close()
                        model.edit { it.rename(key, label).setKind(key, kind) }
                    },
                    onDismiss = close,
                )
            }
        }
        if (sizing) {
            SizeDialog(
                editing.draft,
                onDone = { columns, rows ->
                    sizing = false
                    model.edit { it.setGrid(columns, rows) ?: it }
                },
                onDismiss = { sizing = false },
            )
        }
        if (editing.conflict) {
            AlertDialog(
                onDismissRequest = model::keepEditing,
                title = { Text(stringResource(R.string.plan_conflict_title)) },
                text = { Text(stringResource(R.string.plan_conflict)) },
                confirmButton = {
                    FlowRow(horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = model::loadTheirs) { Text(stringResource(R.string.plan_reload)) }
                        TextButton(onClick = model::saveAnyway) { Text(stringResource(R.string.plan_save_anyway)) }
                    }
                },
                dismissButton = { TextButton(onClick = model::keepEditing) { Text(stringResource(R.string.plan_keep_editing)) } },
            )
        }
    }
    if (discarding) {
        AlertDialog(
            onDismissRequest = { discarding = false },
            title = { Text(stringResource(R.string.plan_discard_title)) },
            confirmButton = {
                TextButton(onClick = {
                    discarding = false
                    onBack()
                }) { Text(stringResource(R.string.plan_discard), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { discarding = false }) { Text(stringResource(R.string.plan_keep_editing)) } },
        )
    }
}

/** The plan, and the panel for it: under it on a phone held upright, beside it otherwise. */
@Composable
private fun Editing(
    editing: Editor.Editing,
    model: PlanEditorViewModel,
    onRename: (Int) -> Unit,
    onAdd: () -> Unit,
) {
    val enabled = !editing.saving
    val problem: (@Composable () -> Unit)? = editing.problem?.let { { SaveProblemNote(it, model::retry) } }
    val devices = editing.devices
    val names =
        remember(devices) {
            devices.relays.orEmpty().associate { PlaceKey(PlanPlace.RELAY, it.id) to it.label } +
                devices.sensors.orEmpty().associate { PlaceKey(PlanPlace.SENSOR, it.id) to it.label }
        }
    val drop = remember { PlanDrop() }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { drop.overlay = it }, contentAlignment = AbsoluteAlignment.TopLeft) {
        val canvas = @Composable { modifier: Modifier ->
            EditorCanvas(
                editing.draft,
                editing.selection,
                editing.chosenPlace,
                names,
                enabled,
                model::select,
                model::selectPlace,
                model::edit,
                drop,
                modifier,
            )
        }
        val tray = @Composable {
            Tray(editing, enabled, drop, model::put, model::drop, model::loadDevices, model::removeMissing)
        }
        val panel = @Composable { modifier: Modifier ->
            EditorPanel(
                editing.draft,
                editing.selection,
                editing.chosenPlace,
                names,
                enabled,
                problem,
                model::edit,
                onRename,
                onAdd,
                tray,
                modifier,
            )
        }
        if (maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                canvas(Modifier.weight(1f).fillMaxHeight())
                panel(Modifier.width(PANEL_WIDTH).fillMaxHeight())
            }
        } else {
            val most = maxHeight * PANEL_SHARE
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                canvas(Modifier.weight(1f).fillMaxWidth())
                panel(Modifier.fillMaxWidth().heightIn(max = most))
            }
        }
        GhostLayer(drop)
    }
}

@Composable
private fun SaveProblemNote(
    problem: SaveProblem,
    onRetry: () -> Unit,
) {
    val words =
        when (problem) {
            SaveProblem.NotSaved -> R.string.plan_not_saved
            is SaveProblem.MaybeSaved -> R.string.plan_maybe_saved
            SaveProblem.Forbidden -> R.string.plan_forbidden
            SaveProblem.Unsupported -> R.string.plan_unsupported
            SaveProblem.Refused -> R.string.plan_refused
            is SaveProblem.Failed -> writeMessageFor(problem.kind)
        }
    Problem(stringResource(words))
    if (problem == SaveProblem.NotSaved || problem is SaveProblem.MaybeSaved) {
        TextButton(onClick = onRetry) { Text(stringResource(R.string.try_again)) }
    }
}

private const val NEW = -1
private val PANEL_WIDTH = 280.dp
private const val PANEL_SHARE = 0.45f
