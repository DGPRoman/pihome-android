package io.github.dgproman.pihome.hub

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject

/** One change the hub announced on its event stream. See [Hub.events]. */
sealed interface HouseEvent {
    /** Every relay, as it is now: at the start, and after any of them changed. */
    data class Relays(
        val relays: List<Relay>,
    ) : HouseEvent

    /** Every sensor, as it is now. Sent at the start. */
    data class Sensors(
        val sensors: List<Sensor>,
    ) : HouseEvent

    /** One sensor, after it reported. */
    data class SensorChanged(
        val sensor: Sensor,
    ) : HouseEvent
}

/** One server-sent event: its name and its data, the data lines joined. */
internal data class ServerSentEvent(
    val name: String,
    val data: String,
)

/**
 * Group the lines of a `text/event-stream` into events, as the HTML standard
 * reads them. Comments, `id` and `retry` are dropped: the hub opens every stream
 * with the whole house, so nothing needs resuming from an id, and when to
 * reconnect is the app's to decide.
 */
internal fun Flow<String>.serverSentEvents(): Flow<ServerSentEvent> =
    flow {
        var name = ""
        val data = StringBuilder()
        var hasData = false
        collect { line ->
            if (line.isEmpty()) {
                if (hasData) emit(ServerSentEvent(name.ifEmpty { "message" }, data.toString()))
                name = ""
                data.clear()
                hasData = false
                return@collect
            }
            if (line.startsWith(':')) return@collect
            val field = line.substringBefore(':')
            val value = line.substringAfter(':', "").removePrefix(" ")
            when (field) {
                "event" -> {
                    name = value
                }

                "data" -> {
                    if (hasData) data.append('\n')
                    data.append(value)
                    hasData = true
                }
            }
        }
    }

/** The house event in [event], or null for one this client does not know. */
internal fun houseEventFrom(event: ServerSentEvent): HouseEvent? =
    when (event.name) {
        "relays" -> {
            HouseEvent.Relays(HubJson.decodeFromString(RelaysWire.serializer(), event.data).relays)
        }

        "sensors" -> {
            HouseEvent.Sensors(HubJson.decodeFromString(SensorsWire.serializer(), event.data).sensors.map(::sensorFrom))
        }

        "sensor" -> {
            HouseEvent.SensorChanged(sensorFrom(HubJson.decodeFromString(JsonObject.serializer(), event.data)))
        }

        // A newer hub may say more. What this client cannot read, it leaves.
        else -> {
            null
        }
    }

@kotlinx.serialization.Serializable
private class RelaysWire(
    val relays: List<Relay>,
)

@kotlinx.serialization.Serializable
private class SensorsWire(
    val sensors: List<JsonObject>,
)
