package io.github.dgproman.pihome.plan

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.dgproman.pihome.hub.HousePlan
import io.github.dgproman.pihome.hub.Hub
import io.github.dgproman.pihome.hub.HubErrorKind
import io.github.dgproman.pihome.hub.HubException
import io.github.dgproman.pihome.hub.PlanPlace
import io.github.dgproman.pihome.hub.Relay
import io.github.dgproman.pihome.hub.Sensor
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The plan editor, from reading the plan to saving it. */
sealed interface Editor {
    data object Loading : Editor

    data class Failed(
        val kind: HubErrorKind,
    ) : Editor

    /** The hub is too old to keep a plan. */
    data object Unsupported : Editor

    data class Editing(
        val history: History,
        /** The key of the area chosen, if any. */
        val selection: Int? = null,
        val saving: Boolean = false,
        val problem: SaveProblem? = null,
        /** Somebody else saved a plan since this one was read. */
        val conflict: Boolean = false,
        /** The relay or sensor chosen, if any. Never at the same time as an area. */
        val chosenPlace: PlaceKey? = null,
        val devices: Devices = Devices(),
    ) : Editor {
        val draft: PlanDraft get() = history.draft

        val maySave: Boolean get() = !saving && draft.dirty && draft.problems().isEmpty()

        /** The relays not on the plan, of those read. */
        val unplacedRelays: List<Relay>
            get() = devices.relays.orEmpty().filter { draft.place(PlaceKey(PlanPlace.RELAY, it.id)) == null }

        val unplacedSensors: List<Sensor>
            get() = devices.sensors.orEmpty().filter { draft.place(PlaceKey(PlanPlace.SENSOR, it.id)) == null }

        /** Places of relays and sensors the hub no longer has. Only known once both were read. */
        val missing: List<PlanPlace>
            get() {
                val relays = devices.relays ?: return emptyList()
                val sensors = devices.sensors ?: return emptyList()
                return draft.missing(relays.map { it.id }.toSet(), sensors.map { it.id }.toSet())
            }
    }
}

/** The relays and sensors there are to put on the plan, as far as they were read. */
data class Devices(
    val relays: List<Relay>? = null,
    val sensors: List<Sensor>? = null,
    val reading: Boolean = false,
    /** Why the last read of either failed. */
    val failure: HubErrorKind? = null,
) {
    val complete: Boolean get() = relays != null && sensors != null
}

/** Why the last save did not end the editing. */
sealed interface SaveProblem {
    /** The hub kept the plan as it was. Saving again may work. */
    data object NotSaved : SaveProblem

    /** No answer, and the plan could not be read to tell. Asking again compares once more. */
    data class MaybeSaved(
        val sent: HousePlan,
    ) : SaveProblem

    data object Forbidden : SaveProblem

    /** The hub no longer keeps a plan, as after going back to an older version. */
    data object Unsupported : SaveProblem

    /** The hub would not take what was sent. */
    data object Refused : SaveProblem

    data class Failed(
        val kind: HubErrorKind,
    ) : SaveProblem
}

/**
 * The house plan being drawn: read once, changed here, and saved whole.
 *
 * The relays and sensors are read after the plan, and drawing does not wait
 * for them nor stop when they fail. Nothing is read again while drawing, and
 * the draft lives only here: it lasts as long as the screen, turning the phone
 * included, and not past the process.
 *
 * **A save is never sent twice blind.** When its answer is lost, or the hub
 * says the plan changed, the plan is read: if it is what was sent, the save
 * worked; if it is still the one drawn over, it did not; otherwise somebody
 * else saved in between, and the person chooses whose plan stays.
 */
class PlanEditorViewModel(
    private val hub: Hub,
    /** The hub refused the session. */
    private val onRefused: () -> Unit,
    /** The hub said this account may not do something. Its role may have changed. */
    private val onForbidden: () -> Unit,
) : ViewModel() {
    private val editor = MutableStateFlow<Editor>(Editor.Loading)
    val state: StateFlow<Editor> = editor.asStateFlow()

    private val done = MutableStateFlow(false)

    /** True once the plan is saved: the editor has nothing more to do. */
    val saved: StateFlow<Boolean> = done.asStateFlow()

    /** Set by the first refusal. Nothing more is sent. */
    private var stopped = false

    init {
        load()
    }

    /** Read the plan, throwing away any draft. */
    fun load() {
        if (stopped) return
        editor.value = Editor.Loading
        viewModelScope.launch {
            editor.value =
                try {
                    Editor.Editing(History(PlanDraft.of(hub.plan())), devices = Devices(reading = true))
                } catch (e: HubException) {
                    Log.i(TAG, "the plan was not read: ${e.kind}", e)
                    failed(e.kind)
                    if (e.kind == HubErrorKind.NOT_FOUND) Editor.Unsupported else Editor.Failed(e.kind)
                }
            if (editor.value is Editor.Editing) readDevices()
        }
    }

    /** Read the relays and sensors again, as after they failed. */
    fun loadDevices() {
        val current = editor.value as? Editor.Editing ?: return
        if (stopped || current.devices.reading) return
        editing { it.copy(devices = it.devices.copy(reading = true, failure = null)) }
        viewModelScope.launch { readDevices() }
    }

    private suspend fun readDevices() =
        coroutineScope {
            val relays = async { attempt { hub.relays() } }
            val sensors = async { attempt { hub.sensors() } }
            val (r, rFailure) = relays.await()
            val (s, sFailure) = sensors.await()
            // What was read before stays, should this read fail.
            editing { it.copy(devices = Devices(r ?: it.devices.relays, s ?: it.devices.sensors, false, rFailure ?: sFailure)) }
        }

    private suspend fun <T> attempt(call: suspend () -> T): Pair<T?, HubErrorKind?> =
        try {
            call() to null
        } catch (e: HubException) {
            Log.i(TAG, "the devices were not read: ${e.kind}", e)
            failed(e.kind)
            null to e.kind
        }

    fun select(key: Int?) = editing { it.copy(selection = key?.takeIf { k -> it.draft.area(k) != null }, chosenPlace = null) }

    fun selectPlace(key: PlaceKey?) = editing { it.copy(chosenPlace = key?.takeIf { k -> it.draft.place(k) != null }, selection = null) }

    /** [key] onto the plan, near the middle of the chosen area or else of the plan, and chosen. */
    fun put(key: PlaceKey) =
        editing { current ->
            if (current.saving) return@editing current
            val draft = current.draft
            val area = current.selection?.let(draft::area)
            val fx = area?.let { (it.x + it.width / 2.0) / draft.columns } ?: 0.5
            val fy = area?.let { (it.y + it.height / 2.0) / draft.rows } ?: 0.5
            current.copy(history = current.history.then(draft.placeNear(key, fx, fy)), selection = null, chosenPlace = key)
        }

    /** [key] onto the plan where it was let go, at fractions [fx], [fy], and chosen. */
    fun drop(
        key: PlaceKey,
        fx: Double,
        fy: Double,
    ) = editing { current ->
        if (current.saving) return@editing current
        val next = current.history.then(current.draft.place(key, fx, fy))
        current.copy(history = next, selection = null, chosenPlace = key.takeIf { next.draft.place(it) != null })
    }

    /** Places of relays and sensors the hub no longer has, off the plan. Only once both were read. */
    fun removeMissing() {
        val current = editor.value as? Editor.Editing ?: return
        val relays = current.devices.relays ?: return
        val sensors = current.devices.sensors ?: return
        edit { it.forgetMissing(relays.map { r -> r.id }.toSet(), sensors.map { s -> s.id }.toSet()) }
    }

    /** One step to undo: a finished gesture, a button, a dialog. */
    fun edit(change: (PlanDraft) -> PlanDraft) =
        editing { current ->
            if (current.saving) return@editing current
            current.kept(current.history.then(change(current.draft)))
        }

    /** A new area, chosen. */
    fun addArea(
        kind: String,
        label: String,
    ) = editing { current ->
        if (current.saving || current.draft.areas.size >= MAX_AREAS) return@editing current
        val next = current.history.then(current.draft.addArea(kind, label))
        current.copy(
            history = next,
            selection =
                next.draft.areas
                    .last()
                    .key,
            chosenPlace = null,
        )
    }

    fun undo() =
        editing { current ->
            if (current.saving) return@editing current
            current.kept(current.history.undo())
        }

    fun save() {
        val current = editor.value as? Editor.Editing ?: return
        if (stopped || !current.maySave) return
        // The base may be out of date: find out first.
        if (current.problem is SaveProblem.MaybeSaved) return retry()
        put(current.draft.toPlan())
    }

    /** Again whatever the last save left undecided. */
    fun retry() {
        val current = editor.value as? Editor.Editing ?: return
        if (stopped || current.saving) return
        when (val problem = current.problem) {
            is SaveProblem.MaybeSaved -> {
                editing { it.copy(saving = true, problem = null) }
                viewModelScope.launch { settle(problem.sent) }
            }

            else -> {
                save()
            }
        }
    }

    /** Somebody else's plan, in place of the draft. */
    fun loadTheirs() = load()

    /** The draft over whatever plan the hub has now. */
    fun saveAnyway() {
        val current = editor.value as? Editor.Editing ?: return
        if (stopped || current.saving) return
        editing { it.copy(saving = true, conflict = false, problem = null) }
        viewModelScope.launch {
            val theirs =
                try {
                    hub.plan()
                } catch (e: HubException) {
                    Log.i(TAG, "the plan was not read: ${e.kind}", e)
                    failed(e.kind)
                    editing { it.copy(saving = false, problem = problemOf(e.kind)) }
                    return@launch
                }
            send(current.draft.toPlan().copy(revision = theirs.revision))
        }
    }

    fun keepEditing() = editing { it.copy(conflict = false) }

    private fun put(plan: HousePlan) {
        editing { it.copy(saving = true, problem = null, conflict = false) }
        viewModelScope.launch { send(plan) }
    }

    private suspend fun send(plan: HousePlan) {
        try {
            hub.setPlan(plan)
            done.value = true
        } catch (e: HubException) {
            Log.i(TAG, "the plan was not saved: ${e.kind}", e)
            when (e.kind) {
                HubErrorKind.CONFLICT, HubErrorKind.UNREADABLE, HubErrorKind.TIMEOUT -> {
                    settle(plan)
                }

                else -> {
                    failed(e.kind)
                    editing { it.copy(saving = false, problem = problemOf(e.kind)) }
                }
            }
        }
    }

    /** Whether [sent] was saved, as the plan the hub has now tells. */
    private suspend fun settle(sent: HousePlan) {
        val now =
            try {
                hub.plan()
            } catch (e: HubException) {
                Log.i(TAG, "the plan was not read: ${e.kind}", e)
                failed(e.kind)
                editing { it.copy(saving = false, problem = SaveProblem.MaybeSaved(sent)) }
                return
            }
        when {
            sameContent(now, sent) -> {
                val current = editor.value as? Editor.Editing
                if (current == null || sameContent(current.draft.toPlan(), sent)) {
                    done.value = true
                } else {
                    // Saved, but changed since: go on over what was saved.
                    editing { it.copy(history = it.history.rebase(now), saving = false, problem = null) }
                }
            }

            now.revision == sent.revision -> {
                editing { it.copy(saving = false, problem = SaveProblem.NotSaved) }
            }

            else -> {
                editing { it.copy(saving = false, conflict = true) }
            }
        }
    }

    /** [next] as the history, and the choice as far as it is still there. */
    private fun Editor.Editing.kept(next: History) =
        copy(
            history = next,
            selection = selection?.takeIf { next.draft.area(it) != null },
            chosenPlace = chosenPlace?.takeIf { next.draft.place(it) != null },
        )

    private fun problemOf(kind: HubErrorKind): SaveProblem =
        when (kind) {
            HubErrorKind.FORBIDDEN -> SaveProblem.Forbidden
            HubErrorKind.NOT_FOUND -> SaveProblem.Unsupported
            HubErrorKind.MALFORMED -> SaveProblem.Refused
            else -> SaveProblem.Failed(kind)
        }

    private fun editing(change: (Editor.Editing) -> Editor.Editing) {
        editor.update { if (it is Editor.Editing) change(it) else it }
    }

    private fun failed(kind: HubErrorKind) {
        when (kind) {
            HubErrorKind.UNAUTHORIZED -> {
                if (!stopped) {
                    stopped = true
                    onRefused()
                }
            }

            HubErrorKind.FORBIDDEN -> {
                onForbidden()
            }

            else -> {}
        }
    }

    private companion object {
        const val TAG = "PlanEditor"
    }
}
