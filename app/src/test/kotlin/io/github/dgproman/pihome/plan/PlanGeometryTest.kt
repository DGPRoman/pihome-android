package io.github.dgproman.pihome.plan

import io.github.dgproman.pihome.house.RelayRow
import io.github.dgproman.pihome.hub.HousePlan
import io.github.dgproman.pihome.hub.PlanArea
import io.github.dgproman.pihome.hub.PlanPlace
import io.github.dgproman.pihome.hub.Reading
import io.github.dgproman.pihome.hub.Relay
import io.github.dgproman.pihome.hub.Sensor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class PlanGeometryTest {
    private val porch = RelayRow(Relay("porch", "Porch light", on = false))
    private val gate = RelayRow(Relay("gate", "Gate light", on = true))
    private val yard = Sensor("yard", "Yard", false, 300.0, null, Reading.Never, Reading.Never, Reading.Never)
    private val hall = Sensor("hall", "Hall", false, 300.0, null, Reading.Never, Reading.Never, Reading.Never)

    private fun plan(
        areas: List<PlanArea> = emptyList(),
        places: List<PlanPlace> = emptyList(),
    ) = HousePlan(1, 16, 12, areas, places)

    @Test
    fun `a plan fits the width it is given`() {
        assertEquals(22.5f, fitWidth(16, 12, 360f), 0.001f)
        assertEquals(0f, fitWidth(16, 12, 0f))
        assertEquals(0f, fitWidth(0, 12, 360f))
        assertEquals(0f, fitWidth(16, 12, Float.NaN))
    }

    @Test
    fun `a plan fits both ways in the space it is given, wide or tall`() {
        val wide = fit(16, 12, 360f, 600f)
        assertTrue(16 * wide <= 360f && 12 * wide <= 600f)
        assertEquals(22.5f, wide, 0.001f)

        val tall = fit(8, 20, 360f, 600f)
        assertTrue(8 * tall <= 360f && 20 * tall <= 600f)
        assertEquals(30f, tall, 0.001f)

        assertEquals(0f, fit(16, 12, 0f, 600f))
        assertEquals(0f, fit(16, 0, 360f, 600f))
    }

    @Test
    fun `a place is kept on the plan`() {
        assertEquals(Point(180f, 150f), placeCenter(0.5, 0.5, 360f, 300f))
        assertEquals(Point(0f, 300f), placeCenter(-1.0, 2.0, 360f, 300f))
        assertEquals(Point(180f, 150f), placeCenter(Double.NaN, Double.NaN, 360f, 300f))
    }

    @Test
    fun `markers are the places of relays and sensors the hub reports, and nothing else`() {
        val places =
            listOf(
                PlanPlace(PlanPlace.SENSOR, "yard", 0.1, 0.2),
                PlanPlace(PlanPlace.RELAY, "porch", 0.3, 0.4),
                PlanPlace(PlanPlace.RELAY, "gone", 0.5, 0.5),
                PlanPlace("camera", "gate", 0.5, 0.5),
            )

        val markers = markersOf(plan(places = places), listOf(porch, gate), listOf(yard, hall))

        assertEquals(listOf(Marker.ForRelay(porch, 0.3, 0.4), Marker.ForSensor(yard, 0.1, 0.2)), markers)
    }

    @Test
    fun `what the plan does not place is left for under it`() {
        val places = listOf(PlanPlace(PlanPlace.RELAY, "porch", 0.3, 0.4), PlanPlace(PlanPlace.SENSOR, "yard", 0.1, 0.2))

        assertEquals(Unplaced(listOf(gate), listOf(hall)), unplaced(plan(places = places), listOf(porch, gate), listOf(yard, hall)))
    }

    @Test
    fun `one room drawn as several areas is labelled once, in the largest`() {
        val areas =
            listOf(
                PlanArea("room", "Living room", 0, 0, 2, 2),
                PlanArea("kitchen", "Kitchen", 2, 0, 3, 3),
                PlanArea("room", "Living room", 0, 2, 4, 4),
                PlanArea("room", "Kitchen", 5, 0, 1, 1),
                PlanArea("hall", "Hall", 6, 0, 2, 2),
                PlanArea("hall", "Hall", 8, 0, 2, 2),
            )

        assertEquals(setOf(1, 2, 3, 4), labelGroups(areas))
    }

    @Test
    fun `two markers in one cell are moved apart, on a phone's width`() {
        // 360dp at a density of 3, 16 cells across: a cell is 22.5dp, a marker 48dp.
        val width = 1080f
        val height = 810f
        val cell = PlanPlace(PlanPlace.RELAY, "a", 7.5 / 16, 5.5 / 12)
        val center = placeCenter(cell.x, cell.y, width, height)

        val apart = resolveOverlaps(mapOf("a" to center, "b" to center), 144f, width, height)

        val (a, b) = apart.getValue("a") to apart.getValue("b")
        assertTrue(hypot(a.x - b.x, a.y - b.y) >= 143.9f)
        assertEquals(apart, resolveOverlaps(mapOf("b" to center, "a" to center), 144f, width, height))
    }

    @Test
    fun `ten markers in one cell end somewhere, on the plan`() {
        val center = Point(500f, 400f)
        val many = (0 until 10).associate { "m$it" to center }

        val apart = resolveOverlaps(many, 144f, 1080f, 810f)

        assertEquals(10, apart.size)
        apart.values.forEach {
            assertTrue(it.x.isFinite() && it.y.isFinite())
            assertTrue(it.x in 72f..1008f && it.y in 72f..738f)
        }
    }

    @Test
    fun `markers already apart stay where they are`() {
        val spots = mapOf("a" to Point(100f, 100f), "b" to Point(400f, 400f))

        assertEquals(spots, resolveOverlaps(spots, 144f, 1080f, 810f))
    }

    private val drawn =
        listOf(
            DraftArea(0, "room", "Hall", 0, 0, 8, 6),
            DraftArea(1, "kitchen", "Kitchen", 2, 2, 4, 4),
            DraftArea(2, "other", "Closet", 10, 0, 1, 1),
        )

    @Test
    fun `a touch takes the chosen area's corner, else the area on top, else nothing`() {
        val cell = 20f
        // By the kitchen's bottom right corner, inside it.
        val corner = Point(118f, 118f)
        assertEquals(Hit.Handle(1), hitTest(drawn, 1, corner, cell, handlePx = 48f))
        assertEquals(Hit.Area(1), hitTest(drawn, null, corner, cell, handlePx = 48f))
        assertEquals(Hit.Area(1), hitTest(drawn, 0, corner, cell, handlePx = 48f))
        assertEquals(Hit.Area(1), hitTest(drawn, 0, Point(50f, 50f), cell, handlePx = 48f))
        assertEquals(Hit.Area(0), hitTest(drawn, null, Point(10f, 10f), cell, handlePx = 48f))
        assertEquals(Hit.Nothing, hitTest(drawn, null, Point(300f, 200f), cell, handlePx = 48f))
        assertEquals(Hit.Nothing, hitTest(drawn, 1, corner, 0f, handlePx = 48f))
    }

    @Test
    fun `an area one cell wide can be taken by its middle when chosen`() {
        assertEquals(Hit.Area(2), hitTest(drawn, 2, Point(210f, 10f), 20f, handlePx = 48f))
        assertEquals(Hit.Handle(2), hitTest(drawn, 2, Point(219f, 19f), 20f, handlePx = 48f))
    }

    @Test
    fun `a touch takes the nearest relay or sensor whose circle it is in, over an area, but not over the chosen corner`() {
        val porch = PlaceKey(PlanPlace.RELAY, "porch")
        val yard = PlaceKey(PlanPlace.SENSOR, "yard")
        val markers = mapOf(porch to Point(50f, 50f), yard to Point(70f, 50f))
        assertEquals(Hit.Place(porch), hitTest(drawn, null, Point(55f, 50f), 20f, 48f, markers, radiusPx = 16f))
        assertEquals(Hit.Place(yard), hitTest(drawn, null, Point(65f, 50f), 20f, 48f, markers, radiusPx = 16f))
        assertEquals(Hit.Area(1), hitTest(drawn, null, Point(50f, 70f), 20f, 48f, markers, radiusPx = 16f))

        val atCorner = mapOf(porch to Point(120f, 120f))
        assertEquals(Hit.Handle(1), hitTest(drawn, 1, Point(119f, 119f), 20f, 48f, atCorner, radiusPx = 16f))
    }

    @Test
    fun `of two relays in one cell, a touch takes the one drawn on top`() {
        val a = PlaceKey(PlanPlace.RELAY, "a")
        val b = PlaceKey(PlanPlace.RELAY, "b")
        val markers = mapOf(a to Point(50f, 50f), b to Point(50f, 50f))
        assertEquals(Hit.Place(b), hitTest(drawn, null, Point(52f, 50f), 20f, 48f, markers, radiusPx = 16f))
    }
}
