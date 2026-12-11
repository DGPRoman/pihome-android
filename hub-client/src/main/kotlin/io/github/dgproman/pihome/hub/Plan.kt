package io.github.dgproman.pihome.hub

import kotlinx.serialization.Serializable

/**
 * The house drawn on a grid: areas in whole cells, and relays and sensors at
 * points on it. Mirrors `HousePlan` in the hub's v1 schema.
 *
 * Sent back whole: a write replaces everything, so whatever this client does
 * not draw must still be in what it sends. Kinds are strings rather than enums
 * for that reason, so that one this app does not know survives a round trip.
 * No field has a default, or the encoder would leave it out of the write.
 */
@Serializable
data class HousePlan(
    /** The revision this was read at. A write names it, and the hub refuses one made over a newer plan. */
    val revision: Long,
    val columns: Int,
    val rows: Int,
    /** In drawing order: a later one is drawn over an earlier one. */
    val areas: List<PlanArea>,
    val places: List<PlanPlace>,
)

/** One area of the house, in whole cells from the top left. */
@Serializable
data class PlanArea(
    /** A room, a garage, a yard: one of the app's kinds, or one it does not know yet. */
    val kind: String,
    val label: String,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

/** Where one relay or sensor is: a fraction of the plan's width and height, from the top left. */
@Serializable
data class PlanPlace(
    /** [RELAY] or [SENSOR]. */
    val kind: String,
    val id: String,
    val x: Double,
    val y: Double,
) {
    companion object {
        const val RELAY = "relay"
        const val SENSOR = "sensor"
    }
}
