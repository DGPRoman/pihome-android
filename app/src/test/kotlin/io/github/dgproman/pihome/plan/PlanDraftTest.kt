package io.github.dgproman.pihome.plan

import io.github.dgproman.pihome.hub.HousePlan
import io.github.dgproman.pihome.hub.PlanArea
import io.github.dgproman.pihome.hub.PlanPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanDraftTest {
    private val kitchen = PlanArea("kitchen", "Kitchen", 0, 0, 6, 4)
    private val sauna = PlanArea("sauna", "Sauna", 6, 0, 4, 4)
    private val places =
        listOf(
            PlanPlace(PlanPlace.SENSOR, "yard", 0.5, 0.5),
            PlanPlace("lamp", "x", 0.1, 0.1),
            PlanPlace(PlanPlace.RELAY, "porch", 0.25, 0.25),
        )
    private val base = HousePlan(7, 16, 12, listOf(kitchen, sauna), places)
    private val draft = PlanDraft.of(base)

    @Test
    fun `a draft just read changes nothing`() {
        assertFalse(draft.dirty)
        assertEquals(listOf("Kitchen", "Sauna"), draft.areas.map { it.label })
    }

    @Test
    fun `a new area goes in the first free space, on top, or at the top left when there is none`() {
        val added = PlanDraft.of(base.copy(areas = listOf(kitchen))).addArea("room", "Room")
        assertEquals(DraftArea(1, "room", "Room", 6, 0, 4, 3), added.areas.last())

        val full = PlanDraft.of(base.copy(areas = listOf(PlanArea("yard", "Yard", 0, 0, 16, 12)))).addArea("room", "Room")
        assertEquals(DraftArea(1, "room", "Room", 0, 0, 4, 3), full.areas.last())

        val tiny = PlanDraft.of(base.copy(columns = 2, rows = 2, areas = emptyList())).addArea("room", "Room")
        assertEquals(DraftArea(0, "room", "Room", 0, 0, 2, 2), tiny.areas.single())
    }

    @Test
    fun `an area moves only as far as the grid`() {
        assertEquals(DraftArea(0, "kitchen", "Kitchen", 3, 2, 6, 4), draft.moveArea(0, 3, 2).area(0))
        assertEquals(DraftArea(0, "kitchen", "Kitchen", 10, 8, 6, 4), draft.moveArea(0, 40, 40).area(0))
        assertEquals(DraftArea(0, "kitchen", "Kitchen", 0, 0, 6, 4), draft.moveArea(0, -5, -1).area(0))
        assertEquals(DraftArea(1, "sauna", "Sauna", 5, 1, 4, 4), draft.nudge(1, -1, 1).area(1))
    }

    @Test
    fun `an area is resized to at least a cell, and no further than the grid`() {
        assertEquals(1 to 1, draft.resizeArea(0, 0, -3).area(0)!!.let { it.width to it.height })
        assertEquals(10 to 12, draft.resizeArea(1, 30, 30).area(1)!!.let { it.width to it.height })
    }

    @Test
    fun `a distance snaps to the nearest whole cell, either way`() {
        assertEquals(3, snap(60f, 20f))
        assertEquals(-2, snap(-35f, 20f))
        assertEquals(0, snap(-9f, 20f))
        assertEquals(0, snap(50f, 0f))
        assertEquals(0, snap(Float.NaN, 20f))
        assertEquals(0, snap(50f, Float.NaN))
    }

    @Test
    fun `kinds and places this app does not know survive, and places go in the hub's order`() {
        val plan = draft.rename(0, "  Big kitchen ").toPlan()

        assertEquals(7, plan.revision)
        assertEquals(listOf("kitchen", "sauna"), plan.areas.map { it.kind })
        assertEquals("Big kitchen", plan.areas[0].label)
        assertEquals(listOf("lamp" to "x", "relay" to "porch", "sensor" to "yard"), plan.places.map { it.kind to it.id })
    }

    @Test
    fun `areas keep their order, and deleting one keeps the rest`() {
        val plan = draft.addArea("room", "Hall").deleteArea(0).toPlan()
        assertEquals(listOf("Sauna", "Hall"), plan.areas.map { it.label })
    }

    @Test
    fun `the same house is the same content, whatever the revision and the order of places`() {
        assertTrue(sameContent(base, base.copy(revision = 9, places = places.reversed())))
        assertFalse(sameContent(base, base.copy(areas = listOf(sauna, kitchen))))
        assertFalse(sameContent(base, base.copy(rows = 13)))
    }

    @Test
    fun `what the hub would refuse is found first`() {
        assertEquals(emptySet<DraftProblem>(), draft.problems())
        assertEquals(setOf(DraftProblem.LABEL), draft.rename(0, "  ").problems())
        assertEquals(setOf(DraftProblem.LABEL), draft.rename(0, "x".repeat(101)).problems())
        assertEquals(emptySet<DraftProblem>(), draft.rename(0, "\uD83C\uDFE0".repeat(100)).problems())
        assertEquals(setOf(DraftProblem.GRID), draft.copy(columns = 3).problems())
        assertEquals(setOf(DraftProblem.GRID), draft.copy(rows = 65).problems())

        val many = (1..MAX_AREAS).fold(draft.copy(areas = emptyList())) { d, _ -> d.addArea("room", "Room") }
        assertEquals(emptySet<DraftProblem>(), many.problems())
        assertEquals(setOf(DraftProblem.TOO_MANY_AREAS), many.addArea("room", "Room").problems())

        val crowded = draft.copy(places = (1..MAX_PLACES + 1).map { PlanPlace(PlanPlace.RELAY, "r$it", 0.5, 0.5) })
        assertEquals(setOf(DraftProblem.TOO_MANY_PLACES), crowded.problems())
    }

    @Test
    fun `undo goes back a change at a time, to a draft that changes nothing`() {
        var history = History(draft)
        assertFalse(history.canUndo)

        history = history.then(draft.moveArea(0, 1, 1))
        history = history.then(history.draft.rename(1, "Steam"))
        history = history.then(history.draft)
        assertTrue(history.draft.dirty)

        history = history.undo()
        assertEquals("Sauna", history.draft.area(1)!!.label)
        history = history.undo()
        assertFalse(history.draft.dirty)
        assertFalse(history.canUndo)
        assertEquals(history, history.undo())
    }

    @Test
    fun `undo keeps the last fifty changes`() {
        val history = (1..60).fold(History(draft)) { h, i -> h.then(h.draft.rename(0, "K$i")) }
        assertEquals(50, history.earlier.size)
        assertEquals(
            "K10",
            history.earlier
                .first()
                .area(0)!!
                .label,
        )
    }

    private val porch = PlaceKey(PlanPlace.RELAY, "porch")
    private val lamp = PlaceKey(PlanPlace.RELAY, "lamp")

    @Test
    fun `a place goes to the middle of its cell, kept on the plan, and not at all for NaN`() {
        val placed = draft.place(lamp, 0.2, 0.9)
        assertEquals(PlanPlace(PlanPlace.RELAY, "lamp", 3.5 / 16, 10.5 / 12), placed.place(lamp))
        assertEquals(PlanPlace(PlanPlace.RELAY, "lamp", 15.5 / 16, 0.5 / 12), draft.place(lamp, 1.0, -3.0).place(lamp))
        assertEquals(PlanPlace(PlanPlace.RELAY, "lamp", 15.5 / 16, 11.5 / 12), draft.place(lamp, Double.POSITIVE_INFINITY, 2.0).place(lamp))
        assertEquals(draft, draft.place(lamp, Double.NaN, 0.5))
        assertEquals(draft, draft.placeNear(lamp, 0.5, Double.NaN))

        // One already on the plan moves, and is not there twice.
        val moved = draft.place(porch, 0.0, 0.0)
        assertEquals(places.size, moved.places.size)
        assertEquals(PlanPlace(PlanPlace.RELAY, "porch", 0.5 / 16, 0.5 / 12), moved.place(porch))
        assertTrue(moved.dirty)
    }

    @Test
    fun `a place nudged moves a cell, and stays on the plan`() {
        // The porch is at a quarter across and down: cell 4 of 16, cell 3 of 12.
        assertEquals(PlanPlace(PlanPlace.RELAY, "porch", 5.5 / 16, 2.5 / 12), draft.nudgePlace(porch, 1, -1).place(porch))
        assertEquals(PlanPlace(PlanPlace.RELAY, "porch", 0.5 / 16, 3.5 / 12), draft.nudgePlace(porch, -40, 0).place(porch))
        assertEquals(draft, draft.nudgePlace(lamp, 1, 0))
    }

    @Test
    fun `a place taken off goes, and others stay`() {
        val off = draft.unplace(porch)
        assertEquals(listOf("yard", "x"), off.places.map { it.id })
        assertEquals(off, off.unplace(porch))
    }

    @Test
    fun `missing relays and sensors are forgotten, and places of other kinds never are`() {
        assertEquals(listOf("yard", "porch"), draft.missing(emptySet(), emptySet()).map { it.id })
        assertEquals(listOf("yard"), draft.missing(setOf("porch"), emptySet()).map { it.id })
        assertEquals(listOf("x", "porch"), draft.forgetMissing(setOf("porch"), emptySet()).places.map { it.id })
        assertEquals(draft, draft.forgetMissing(setOf("porch"), setOf("yard")))
    }

    @Test
    fun `the nearest free cell is the one asked for, else the next nearest, first in reading order`() {
        // The yard sensor is at the middle, in cell 8, 6.
        assertEquals(9 to 6, draft.nearestFree(9.5 / 16, 6.5 / 12))
        assertEquals(7 to 5, draft.nearestFree(0.5, 0.5))
        assertEquals(8 to 6, draft.nearestFree(8.5 / 16, 6.5 / 12, except = PlaceKey(PlanPlace.SENSOR, "yard")))
        assertEquals(PlanPlace(PlanPlace.RELAY, "lamp", 7.5 / 16, 5.5 / 12), draft.placeNear(lamp, 0.5, 0.5).place(lamp))

        val tiny = PlanDraft.of(HousePlan(0, 1, 1, emptyList(), listOf(PlanPlace(PlanPlace.RELAY, "porch", 0.5, 0.5))))
        assertEquals(null, tiny.nearestFree(0.5, 0.5))
        assertEquals(2, tiny.placeNear(lamp, 0.5, 0.5).places.size)
    }

    @Test
    fun `a grid grows and shrinks at the right and bottom, and places keep their spot`() {
        val grown = draft.setGrid(32, 24)!!
        assertEquals(listOf(kitchen, sauna), grown.toPlan().areas)
        assertEquals(PlanPlace(PlanPlace.RELAY, "porch", 0.125, 0.125), grown.place(porch))
        assertEquals(PlanPlace(PlanPlace.SENSOR, "yard", 0.25, 0.25), grown.place(PlaceKey(PlanPlace.SENSOR, "yard")))
        assertEquals(0.05, grown.place(PlaceKey("lamp", "x"))!!.y, 1e-9)

        // The sauna ends at column 10; the yard sensor is 8 columns across and 6 rows down.
        val shrunk = draft.setGrid(10, 7)!!
        assertEquals(4.0 / 10, shrunk.place(porch)!!.x, 1e-9)
        assertEquals(6.0 / 7, shrunk.place(PlaceKey(PlanPlace.SENSOR, "yard"))!!.y, 1e-9)
        assertEquals(draft, draft.setGrid(16, 12))
        assertEquals(draft, draft.setGrid(10, 7)!!.setGrid(16, 12))
        assertFalse(draft.setGrid(11, 9)!!.setGrid(16, 12)!!.dirty)
        assertEquals(draft, draft.setGrid(25, 30)!!.setGrid(16, 12))
    }

    @Test
    fun `a grid is not shrunk past an area or a place, nor beyond the hub's bounds`() {
        assertNull(draft.setGrid(9, 12))
        assertNull(draft.setGrid(16, 3))
        assertNull(PlanDraft.of(base.copy(areas = emptyList())).setGrid(7, 12))
        assertNull(PlanDraft.of(base.copy(areas = emptyList())).setGrid(16, 5))
        // On the edge is still on the plan.
        assertEquals(8, PlanDraft.of(base.copy(areas = emptyList())).setGrid(8, 6)!!.columns)
        val edge = PlanDraft.of(HousePlan(1, 25, 12, emptyList(), listOf(PlanPlace(PlanPlace.RELAY, "e", 7.0 / 25, 0.5))))
        assertEquals(
            1.0,
            edge
                .setGrid(7, 12)!!
                .places
                .single()
                .x,
            0.0,
        )
        assertNull(draft.setGrid(65, 12))
        assertNull(PlanDraft.of(base.copy(areas = emptyList(), places = emptyList())).setGrid(3, 4))
        assertEquals(4, PlanDraft.of(base.copy(areas = emptyList(), places = emptyList())).setGrid(4, 4)!!.rows)
    }
}
