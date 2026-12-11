package io.github.dgproman.pihome.house

import io.github.dgproman.pihome.hub.HousePlan
import io.github.dgproman.pihome.hub.HubErrorKind
import io.github.dgproman.pihome.hub.PlanArea
import io.github.dgproman.pihome.hub.PlanPlace
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class PlanShownTest {
    private val now = Instant.parse("2026-10-05T12:00:00Z")
    private val empty = HousePlan(0, 16, 12, emptyList(), emptyList())
    private val withArea = empty.copy(revision = 1, areas = listOf(PlanArea("room", "Kitchen", 0, 0, 4, 4)))
    private val withPlace = empty.copy(revision = 1, places = listOf(PlanPlace(PlanPlace.RELAY, "porch", 0.5, 0.5)))

    @Test
    fun `a plan with areas or places shows the view chosen, and offers the other`() {
        for (plan in listOf(withArea, withPlace)) {
            for (view in HouseView.entries) {
                assertEquals(
                    PlanShown(view, toggle = true),
                    effectiveView(view, Section(plan, now), unsupported = false, mayChange = false),
                )
            }
        }
    }

    @Test
    fun `the plan chosen and still being read is shown as being read`() {
        assertEquals(
            PlanShown(HouseView.PLAN, toggle = true),
            effectiveView(HouseView.PLAN, Section(), unsupported = false, mayChange = false),
        )
    }

    @Test
    fun `the plan chosen and failing with nothing to show is shown failing`() {
        assertEquals(
            PlanShown(HouseView.PLAN, toggle = true),
            effectiveView(HouseView.PLAN, Section(failure = HubErrorKind.OFFLINE), unsupported = false, mayChange = false),
        )
    }

    @Test
    fun `a hub with no plan, or an empty one, shows the list with no way to the plan`() {
        for (view in HouseView.entries) {
            assertEquals(PlanShown(HouseView.LIST, toggle = false), effectiveView(view, Section(), unsupported = true, mayChange = false))
            assertEquals(
                PlanShown(HouseView.LIST, toggle = false),
                effectiveView(view, Section(empty, now), unsupported = false, mayChange = false),
            )
        }
    }

    @Test
    fun `one who may change the house is offered an empty plan, to draw it`() {
        for (view in HouseView.entries) {
            assertEquals(PlanShown(view, toggle = true), effectiveView(view, Section(empty, now), unsupported = false, mayChange = true))
            assertEquals(PlanShown(HouseView.LIST, toggle = false), effectiveView(view, Section(), unsupported = true, mayChange = true))
        }
    }

    @Test
    fun `the list chosen while the plan is read is the list`() {
        assertEquals(
            PlanShown(HouseView.LIST, toggle = false),
            effectiveView(HouseView.LIST, Section(), unsupported = false, mayChange = false),
        )
    }
}
