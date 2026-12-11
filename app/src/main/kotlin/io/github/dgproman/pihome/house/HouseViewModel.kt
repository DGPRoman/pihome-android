package io.github.dgproman.pihome.house

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.dgproman.pihome.hub.HouseEvent
import io.github.dgproman.pihome.hub.Hub
import io.github.dgproman.pihome.hub.HubErrorKind
import io.github.dgproman.pihome.hub.HubException
import io.github.dgproman.pihome.hub.Relay
import io.github.dgproman.pihome.hub.Sensor
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration

/**
 * The house as the hub reports it while the screen is in view, and the relays
 * switched from it, and their automation turned off and on.
 *
 * **News arrives live where the hub can send it.** While the screen is in view
 * the hub's event stream is followed, and relays and sensors change on the
 * screen as they change in the house. Everything is still read every
 * [LIVE_POLL_EVERY] as a safety net, and for what the stream does not carry.
 * When the stream breaks it is opened again, and since it opens with the whole
 * house, the screen is current the moment it is back; a phone unlocked after an
 * hour is current within a second. Until then, and with a hub that has no
 * stream, everything is read every [POLL_EVERY] instead.
 *
 * Everything runs on the main thread, so the bookkeeping below needs no locks:
 * only one thing changes it at a time.
 *
 * **A press is shown at once.** The switch moves before the hub answers, and
 * moves back if the hub refuses: but only if it still shows what this press put
 * there, since anything else is newer than this press's memory of the past.
 * When the answer is lost rather than a refusal, it stays where it was pressed
 * and says it is not sure (see [mayHaveHappened]).
 *
 * **A poll never undoes a press.** A read of the relays that overlaps a press
 * may carry the state from before it, whichever of the two the hub served
 * first. So no read starts while a press is under way, a press cancels any
 * read in flight, and a read's answer is dropped when a press began after it
 * or has not finished. Every press ends with a read of its own, which is what
 * settles it.
 *
 * **The first refusal of the session stops everything.** The hub counts each
 * one against this phone's address, and locks the address out after a few. So
 * the relays are read first, alone, and the rest only once they answered: a
 * session that has ended costs one refusal, not four.
 */
class HouseViewModel(
    private val hub: Hub,
    private val clock: Clock,
    /** The hub refused the session. The gate ends it, and with it this screen. */
    private val onRefused: () -> Unit,
    /** The hub said this account may not do something. Its role may have changed. */
    private val onForbidden: () -> Unit,
    /** The hub reported every relay, as it is now. */
    private val onRelays: (List<Relay>) -> Unit = {},
) : ViewModel() {
    private val house = MutableStateFlow(House())

    val state: StateFlow<House> = house.asStateFlow()

    /** Set by the first refusal. Nothing more is sent. */
    private var stopped = false

    private var round: Job? = null
    private var relayRead: Job? = null

    /** Presses begun so far, so that a read can tell whether one began after it. */
    private var pressesBegun = 0L

    /** Presses under way: a switch, an automation, or all off. */
    private var pressesUnderWay = 0

    /** The event stream is open and has spoken, so what it carries is current. */
    private var live = false

    /** False once the hub said it keeps no plan, until the screen comes back or is pulled. */
    private var askForPlan = true

    /** Reads of the plan begun, so a pull can tell whether the round it joined asked. */
    private var planReads = 0

    /**
     * Keep the house current until cancelled: for as long as the screen is in view.
     *
     * The stream is opened only once the first read has answered, so that a
     * session that has ended costs one refusal, as for any other read.
     */
    suspend fun poll() {
        // The hub may have been updated since.
        askForPlan = true
        refresh().join()
        if (stopped) return
        coroutineScope {
            launch { follow() }
            launch { keepAgesTrue() }
            while (!stopped) {
                // Asked again each second, so the stream opening or breaking in the
                // meantime moves the next read at once rather than after it.
                var waited = Duration.ZERO
                while (waited < if (live) LIVE_POLL_EVERY else POLL_EVERY) {
                    delay(POLL_STEP.toMillis())
                    waited += POLL_STEP
                }
                refresh().join()
            }
        }
    }

    /** Follow the hub's event stream, opening it again whenever it ends, until stopped. */
    private suspend fun follow() {
        var pause = RECONNECT_FIRST
        while (!stopped) {
            try {
                hub.events().collect { event ->
                    live = true
                    pause = RECONNECT_FIRST
                    apply(event)
                }
            } catch (e: HubException) {
                live = false
                if (e.kind == HubErrorKind.NOT_FOUND) {
                    Log.i(TAG, "the hub has no event stream; reading it every $POLL_EVERY instead")
                    return
                }
                Log.i(TAG, "the event stream broke: ${e.kind}", e)
                failed(e.kind)
            }
            live = false
            if (stopped) return
            delay(pause.toMillis())
            pause = minOf(pause.multipliedBy(2), RECONNECT_MAX)
        }
    }

    /**
     * While the stream is live, what it carries is as of now, not as of when it
     * last spoke: it would have said if anything had changed. So the time ages
     * are measured from moves with the clock, and "motion 3 minutes ago" goes on
     * to say 4 when a minute passes with nothing new.
     */
    private suspend fun keepAgesTrue() {
        while (!stopped) {
            delay(AGE_TICK.toMillis())
            if (!live) continue
            val now = clock.instant()
            house.update { current ->
                current.copy(
                    relays = if (current.relays.data != null) current.relays.copy(asOf = now) else current.relays,
                    sensors = if (current.sensors.data != null) current.sensors.copy(asOf = now) else current.sensors,
                )
            }
        }
    }

    private fun apply(event: HouseEvent) {
        val now = clock.instant()
        when (event) {
            is HouseEvent.Relays -> {
                // A press under way ends with a read of its own, and the event may
                // predate it.
                if (pressesUnderWay > 0) return
                onRelays(event.relays)
                house.update { current ->
                    current.copy(relays = Section(fromHub(event.relays, current.relays.data.orEmpty()), now))
                }
            }

            is HouseEvent.Sensors -> {
                house.update { it.copy(sensors = Section(event.sensors, now)) }
            }

            is HouseEvent.SensorChanged -> {
                house.update { current ->
                    val list = current.sensors.data.orEmpty()
                    current.copy(sensors = Section(replaced(list, event.sensor), now))
                }
            }
        }
    }

    private fun replaced(
        sensors: List<Sensor>,
        sensor: Sensor,
    ): List<Sensor> =
        if (sensors.any { it.id == sensor.id }) {
            sensors.map { if (it.id == sensor.id) sensor else it }
        } else {
            sensors + sensor
        }

    /**
     * Read everything once. Asked again while a read is under way, it is that one,
     * so a pull, a retry and a poll arriving together cost one round of requests.
     */
    fun refresh(): Job {
        round?.takeIf { it.isActive }?.let { return it }
        return viewModelScope
            .launch {
                if (stopped) return@launch
                readRelays().join()
                if (stopped) return@launch
                coroutineScope {
                    launch { read({ hub.sensors() }) { section -> copy(sensors = section(sensors)) } }
                    launch { read({ hub.devices() }) { section -> copy(devices = section(devices)) } }
                    launch { read({ hub.rules() }) { section -> copy(rules = section(rules)) } }
                    if (askForPlan) launch { readPlan() }
                }
            }.also { round = it }
    }

    /** The person pulled the screen down: read now, and show that it is happening. */
    fun pull() {
        viewModelScope.launch {
            house.update { it.copy(refreshing = true) }
            val recheck = !askForPlan
            askForPlan = true
            val before = planReads
            try {
                refresh().join()
                // The round joined may have passed the plan before the flag was set.
                if (recheck && planReads == before) readPlan()
            } finally {
                house.update { it.copy(refreshing = false) }
            }
        }
    }

    /**
     * Drive one relay to [on]. Named, not toggled, so a press that reaches the hub
     * twice leaves the circuit where it was asked to be.
     */
    fun setRelay(
        id: String,
        on: Boolean,
    ) {
        val row =
            house.value.relays.data
                ?.find { it.relay.id == id } ?: return
        if (stopped || row.pending) return

        begin()
        updateRelays { rows -> rows.map { if (it.relay.id == id) RelayRow(it.relay.copy(on = on), pending = true) else it } }
        val before = row.relay.on

        viewModelScope.launch {
            try {
                val reply = hub.setRelay(id, on)
                updateRelays { rows -> rows.map { if (it.relay.id == id) RelayRow(reply) else it } }
            } catch (e: HubException) {
                Log.i(TAG, "a relay was not switched: ${e.kind}", e)
                updateRelays { rows ->
                    rows.map {
                        when {
                            it.relay.id != id -> it

                            e.kind.mayHaveHappened -> it.copy(pending = false, failure = e.kind, unconfirmed = true)

                            // Back only if the switch still shows this press.
                            it.relay.on == on -> it.copy(relay = it.relay.copy(on = before), pending = false, failure = e.kind)

                            else -> it.copy(pending = false, failure = e.kind)
                        }
                    }
                }
                failed(e.kind)
            } finally {
                pressesUnderWay--
            }
            readRelays()
        }
    }

    /**
     * Let the hub's automation switch one relay, or stop it from doing so.
     *
     * Turning it off switches the relay off on the hub as well, and cancels any
     * rule's timer on it, so the row shows all of that at once; turning it on
     * switches nothing. Otherwise it is a press like any other: shown at once,
     * put back on a refusal, left in doubt when the answer is lost, and read back.
     * A relay whose hub does not say whether it is automatic has nothing to press.
     */
    fun setAutomatic(
        id: String,
        automatic: Boolean,
    ) {
        val row =
            house.value.relays.data
                ?.find { it.relay.id == id } ?: return
        if (stopped || row.pending || row.relay.automatic == null) return

        begin()
        val before = row.relay
        val expected =
            if (automatic) {
                before.copy(automatic = true)
            } else {
                before.copy(automatic = false, on = false, holdExpiresAt = null)
            }
        updateRelays { rows ->
            rows.map { if (it.relay.id == id) RelayRow(expected, pending = true, pressed = Control.AUTOMATION) else it }
        }

        viewModelScope.launch {
            try {
                val reply = hub.setAutomatic(id, automatic)
                updateRelays { rows -> rows.map { if (it.relay.id == id) RelayRow(reply) else it } }
            } catch (e: HubException) {
                Log.i(TAG, "a relay's automation was not changed: ${e.kind}", e)
                updateRelays { rows ->
                    rows.map {
                        when {
                            it.relay.id != id -> it

                            e.kind.mayHaveHappened -> it.copy(pending = false, failure = e.kind, unconfirmed = true)

                            // Back only if the row still shows this press.
                            it.relay.automatic == automatic -> it.copy(relay = before, pending = false, failure = e.kind)

                            else -> it.copy(pending = false, failure = e.kind)
                        }
                    }
                }
                failed(e.kind)
            } finally {
                pressesUnderWay--
            }
            readRelays()
        }
    }

    /** Switch one relay on, and off again after [seconds]. A press like [setRelay]. */
    fun turnOnFor(
        id: String,
        seconds: Int,
    ) = press(id, Control.SWITCH, { it.copy(on = true) }) { hub.turnOnFor(id, seconds) }

    /** Set or clear the longest one relay may stay on, in seconds. */
    fun setLimit(
        id: String,
        seconds: Int?,
    ) = press(id, Control.LIMIT, { it.copy(maxOnSeconds = seconds) }) { hub.setLimit(id, seconds) }

    /**
     * One press on one relay: shown at once as [expect] says, put back on a
     * refusal, left in doubt when the answer is lost, and read back.
     */
    private fun press(
        id: String,
        control: Control,
        expect: (Relay) -> Relay,
        call: suspend () -> Relay,
    ) {
        val row =
            house.value.relays.data
                ?.find { it.relay.id == id } ?: return
        if (stopped || row.pending) return

        begin()
        val before = row.relay
        val expected = expect(before)
        updateRelays { rows -> rows.map { if (it.relay.id == id) RelayRow(expected, pending = true, pressed = control) else it } }

        viewModelScope.launch {
            try {
                val reply = call()
                updateRelays { rows -> rows.map { if (it.relay.id == id) RelayRow(reply) else it } }
            } catch (e: HubException) {
                Log.i(TAG, "a relay press failed: ${e.kind}", e)
                updateRelays { rows ->
                    rows.map {
                        when {
                            it.relay.id != id -> it
                            e.kind.mayHaveHappened -> it.copy(pending = false, failure = e.kind, unconfirmed = true)
                            it.relay == expected -> it.copy(relay = before, pending = false, failure = e.kind)
                            else -> it.copy(pending = false, failure = e.kind)
                        }
                    }
                }
                failed(e.kind)
            } finally {
                pressesUnderWay--
            }
            readRelays()
        }
    }

    /**
     * Switch every relay off: the control for leaving the house. There is no
     * "all on", because no moment calls for closing every circuit at once.
     */
    fun allOff() {
        val rows = house.value.relays.data ?: return
        if (stopped || house.value.allOff.pending || rows.none { it.relay.on }) return

        begin()
        val before = rows.associate { it.relay.id to it.relay.on }
        house.update { it.copy(allOff = AllOff(pending = true)) }
        updateRelays { list -> list.map { it.copy(relay = it.relay.copy(on = false)) } }

        viewModelScope.launch {
            try {
                val reply = hub.setAllRelays(on = false)
                onRelays(reply)
                house.update { it.copy(allOff = AllOff()) }
                updateRelays { list -> fromHub(reply, list) }
            } catch (e: HubException) {
                Log.i(TAG, "the relays were not all switched off: ${e.kind}", e)
                val unconfirmed = e.kind.mayHaveHappened
                house.update { it.copy(allOff = AllOff(failure = e.kind, unconfirmed = unconfirmed)) }
                if (!unconfirmed) {
                    // Each back, and only where it still shows what this press put there.
                    // Which of them the hub switched before failing is for the hub to say.
                    updateRelays { list ->
                        list.map { row ->
                            val was = before[row.relay.id]
                            if (was != null && !row.relay.on && !row.pending) row.copy(relay = row.relay.copy(on = was)) else row
                        }
                    }
                }
                failed(e.kind)
            } finally {
                pressesUnderWay--
            }
            readRelays()
        }
    }

    private fun begin() {
        pressesBegun++
        pressesUnderWay++
        relayRead?.cancel()
    }

    private fun readRelays(): Job {
        val begunBefore = pressesBegun
        return viewModelScope
            .launch {
                // The press under way ends with a read of its own.
                if (stopped || pressesUnderWay > 0) return@launch
                val answer =
                    try {
                        Result.success(hub.relays())
                    } catch (e: HubException) {
                        Result.failure(e)
                    }
                // Started before a press, or ended during one: it may predate the press.
                if (pressesBegun != begunBefore || pressesUnderWay > 0) return@launch
                answer.fold(
                    onSuccess = { list ->
                        onRelays(list)
                        house.update { current ->
                            current.copy(
                                relays = Section(fromHub(list, current.relays.data.orEmpty()), clock.instant()),
                                // Whatever all off left in doubt, the hub has now answered.
                                allOff = if (current.allOff.unconfirmed) AllOff() else current.allOff,
                            )
                        }
                    },
                    onFailure = { e ->
                        val kind = (e as HubException).kind
                        house.update { it.copy(relays = it.relays.copy(failure = kind)) }
                        failed(kind)
                    },
                )
            }.also { relayRead = it }
    }

    /**
     * The relays as the hub reported them, keeping what each row has to say about
     * its last press. Doubt is settled by the hub's answer; a refusal is kept, so
     * the reason stays beside what was pressed until the relay is pressed again.
     * A row with a press of its own under way is left to that press.
     */
    private fun fromHub(
        relays: List<Relay>,
        rows: List<RelayRow>,
    ): List<RelayRow> {
        val previous = rows.associateBy { it.relay.id }
        return relays.map { relay ->
            val row = previous[relay.id]
            when {
                row?.pending == true -> row
                row?.unconfirmed == true -> RelayRow(relay)
                else -> row?.copy(relay = relay) ?: RelayRow(relay)
            }
        }
    }

    private suspend fun <T> read(
        fetch: suspend () -> T,
        put: House.((Section<T>) -> Section<T>) -> House,
    ) {
        if (stopped) return
        try {
            val data = fetch()
            house.update { it.put { Section(data, clock.instant()) } }
        } catch (e: HubException) {
            house.update { it.put { section -> section.copy(failure = e.kind) } }
            failed(e.kind)
        }
    }

    /** As [read], except that a hub with no plan is not a failure: the house is shown as a list. */
    private suspend fun readPlan() {
        if (stopped) return
        planReads++
        try {
            val plan = hub.plan()
            house.update { it.copy(plan = Section(plan, clock.instant()), planUnsupported = false) }
        } catch (e: HubException) {
            if (e.kind == HubErrorKind.NOT_FOUND) {
                askForPlan = false
                house.update { it.copy(plan = Section(), planUnsupported = true) }
            } else {
                house.update { it.copy(plan = it.plan.copy(failure = e.kind)) }
                failed(e.kind)
            }
        }
    }

    private fun updateRelays(change: (List<RelayRow>) -> List<RelayRow>) {
        house.update { current ->
            val rows = current.relays.data ?: return@update current
            current.copy(relays = current.relays.copy(data = change(rows)))
        }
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

    companion object {
        /** As often as the web client asks: how news arrives while the stream is not open. */
        val POLL_EVERY: Duration = Duration.ofSeconds(10)

        /** While the stream is open, a safety net, and the news for what it does not carry. */
        val LIVE_POLL_EVERY: Duration = Duration.ofSeconds(60)

        private val POLL_STEP: Duration = Duration.ofSeconds(1)

        /** How soon a broken stream is opened again, doubling to [RECONNECT_MAX]. */
        val RECONNECT_FIRST: Duration = Duration.ofSeconds(1)
        val RECONNECT_MAX: Duration = Duration.ofSeconds(30)

        /** How often ages on screen move on while the stream is live. */
        val AGE_TICK: Duration = Duration.ofSeconds(5)

        private const val TAG = "House"
    }
}
