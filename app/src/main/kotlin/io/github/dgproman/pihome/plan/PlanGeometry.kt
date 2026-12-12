package io.github.dgproman.pihome.plan

import io.github.dgproman.pihome.house.RelayRow
import io.github.dgproman.pihome.hub.HousePlan
import io.github.dgproman.pihome.hub.PlanArea
import io.github.dgproman.pihome.hub.PlanPlace
import io.github.dgproman.pihome.hub.Sensor
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** A point on the plan, in pixels from its top left. */
data class Point(
    val x: Float,
    val y: Float,
)

/** The size of one cell for a plan as wide as [widthPx]. 0 for a plan or a width that is not there. */
fun fitWidth(
    columns: Int,
    rows: Int,
    widthPx: Float,
): Float = if (columns <= 0 || rows <= 0 || !(widthPx > 0f)) 0f else widthPx / columns

/** The size of one cell for the whole plan to fit in [maxW] by [maxH]. 0 when it cannot. */
fun fit(
    columns: Int,
    rows: Int,
    maxW: Float,
    maxH: Float,
): Float = if (columns <= 0 || rows <= 0 || !(maxW > 0f) || !(maxH > 0f)) 0f else min(maxW / columns, maxH / rows)

/** Where a place at fractions [fx], [fy] is on a plan [widthPx] by [heightPx], kept on it. */
fun placeCenter(
    fx: Double,
    fy: Double,
    widthPx: Float,
    heightPx: Float,
): Point = Point((fraction(fx) * widthPx).toFloat(), (fraction(fy) * heightPx).toFloat())

private fun fraction(f: Double): Double = if (f.isNaN()) 0.5 else f.coerceIn(0.0, 1.0)

/** A relay or a sensor the plan places, as the hub last reported it. */
sealed interface Marker {
    /** Unique on the plan, and the order markers are settled in. */
    val key: String
    val x: Double
    val y: Double

    data class ForRelay(
        val row: RelayRow,
        override val x: Double,
        override val y: Double,
    ) : Marker {
        override val key: String get() = "${PlanPlace.RELAY}:${row.relay.id}"
    }

    data class ForSensor(
        val sensor: Sensor,
        override val x: Double,
        override val y: Double,
    ) : Marker {
        override val key: String get() = "${PlanPlace.SENSOR}:${sensor.id}"
    }
}

/**
 * The places that name a relay or a sensor the hub reports. Any other is left
 * off the view, and kept in the plan: the hub may report it again.
 */
fun markersOf(
    plan: HousePlan,
    relays: List<RelayRow>,
    sensors: List<Sensor>,
): List<Marker> {
    val rows = relays.associateBy { it.relay.id }
    val byId = sensors.associateBy { it.id }
    return plan.places
        .mapNotNull { place ->
            when (place.kind) {
                PlanPlace.RELAY -> rows[place.id]?.let { Marker.ForRelay(it, place.x, place.y) }
                PlanPlace.SENSOR -> byId[place.id]?.let { Marker.ForSensor(it, place.x, place.y) }
                else -> null
            }
        }.distinctBy { it.key }
        .sortedBy { it.key }
}

/** The relays and sensors the plan does not place. */
data class Unplaced(
    val relays: List<RelayRow>,
    val sensors: List<Sensor>,
)

fun unplaced(
    plan: HousePlan,
    relays: List<RelayRow>,
    sensors: List<Sensor>,
): Unplaced {
    val placed = plan.places.map { it.kind to it.id }.toSet()
    return Unplaced(
        relays = relays.filter { (PlanPlace.RELAY to it.relay.id) !in placed },
        sensors = sensors.filter { (PlanPlace.SENSOR to it.id) !in placed },
    )
}

/**
 * Centres moved apart until none is nearer another than [minDistance], as far
 * as a few rounds manage, and kept [minDistance] / 2 inside the plan.
 *
 * Only for drawing: the plan keeps where they were put. The same markers always
 * land in the same places, as they are settled in the order of their keys.
 */
fun resolveOverlaps(
    centers: Map<String, Point>,
    minDistance: Float,
    widthPx: Float,
    heightPx: Float,
): Map<String, Point> {
    val keys = centers.keys.sorted()
    val xs = FloatArray(keys.size) { centers.getValue(keys[it]).x }
    val ys = FloatArray(keys.size) { centers.getValue(keys[it]).y }
    val inset = minDistance / 2

    fun clamp() {
        for (i in keys.indices) {
            xs[i] = if (widthPx > minDistance) xs[i].coerceIn(inset, widthPx - inset) else widthPx / 2
            ys[i] = if (heightPx > minDistance) ys[i].coerceIn(inset, heightPx - inset) else heightPx / 2
        }
    }
    clamp()
    repeat(ROUNDS) {
        var moved = false
        for (i in keys.indices) {
            for (j in i + 1 until keys.size) {
                val dx = xs[j] - xs[i]
                val dy = ys[j] - ys[i]
                val distance = hypot(dx, dy)
                if (distance >= minDistance - EPSILON) continue
                // Two on the very same spot part in a direction of their own.
                val (ux, uy) =
                    if (distance < EPSILON) {
                        val angle = j * GOLDEN_ANGLE
                        cos(angle).toFloat() to sin(angle).toFloat()
                    } else {
                        dx / distance to dy / distance
                    }
                val push = (minDistance - distance) / 2
                xs[i] -= ux * push
                ys[i] -= uy * push
                xs[j] += ux * push
                ys[j] += uy * push
                moved = true
            }
        }
        clamp()
        if (!moved) return keys.indices.associate { keys[it] to Point(xs[it], ys[it]) }
    }
    return keys.indices.associate { keys[it] to Point(xs[it], ys[it]) }
}

private const val ROUNDS = 32
private const val EPSILON = 0.01f
private const val GOLDEN_ANGLE = 2.39996

/**
 * The areas that carry a label: of those with the same kind and label, which
 * together are one room drawn as several, the largest, and the first of equals.
 */
fun labelGroups(areas: List<PlanArea>): Set<Int> =
    areas.indices
        .groupBy { areas[it].kind to areas[it].label }
        .values
        .map { group -> group.maxBy { areas[it].width * areas[it].height } }
        .toSet()

/** What a touch on the plan being drawn lands on. */
sealed interface Hit {
    /** The corner of the chosen area that resizes it. */
    data class Handle(
        val key: Int,
    ) : Hit

    /** A relay or a sensor's circle. */
    data class Place(
        val key: PlaceKey,
    ) : Hit

    data class Area(
        val key: Int,
    ) : Hit

    data object Nothing : Hit
}

/**
 * What [point], in pixels from the plan's top left, lands on: the chosen area's
 * handle, else the nearest of the [markers] whose circle of [radiusPx] it is in,
 * the last, drawn on top, of two as near, else the area drawn on top there, else
 * nothing. The handle reaches [handlePx] around the bottom right corner, and no
 * more than half a cell, so a small area can still be taken by its middle.
 */
fun hitTest(
    areas: List<DraftArea>,
    selected: Int?,
    point: Point,
    cellPx: Float,
    handlePx: Float,
    markers: Map<PlaceKey, Point> = emptyMap(),
    radiusPx: Float = 0f,
): Hit {
    if (!(cellPx > 0f) || point.x.isNaN() || point.y.isNaN()) return Hit.Nothing
    val chosen = selected?.let { key -> areas.find { it.key == key } }
    if (chosen != null) {
        val corner = Point((chosen.x + chosen.width) * cellPx, (chosen.y + chosen.height) * cellPx)
        if (hypot(point.x - corner.x, point.y - corner.y) <= min(handlePx, cellPx / 2)) return Hit.Handle(chosen.key)
    }
    markers.entries
        .reversed()
        .map { (key, at) -> key to hypot(point.x - at.x, point.y - at.y) }
        .filter { it.second <= radiusPx }
        .minByOrNull { it.second }
        ?.let { return Hit.Place(it.first) }
    val cx = point.x / cellPx
    val cy = point.y / cellPx
    val top = areas.lastOrNull { cx >= it.x && cx < it.x + it.width && cy >= it.y && cy < it.y + it.height }
    return if (top != null) Hit.Area(top.key) else Hit.Nothing
}
