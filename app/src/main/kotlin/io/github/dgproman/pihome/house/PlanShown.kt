package io.github.dgproman.pihome.house

import io.github.dgproman.pihome.hub.HousePlan

/** The view the house screen shows, and whether it offers the other one. */
data class PlanShown(
    val view: HouseView,
    val toggle: Boolean,
)

/**
 * The view to show for the one [stored], given what the hub said of its plan.
 *
 * A plan with nothing on it, or none at all, shows the list without a way to
 * the plan, and the choice is kept for when there is one; except that one who
 * [mayChange] the house is offered an empty plan, to draw it. A plan still
 * being read, or failing to be, is shown as such to whoever chose it.
 */
fun effectiveView(
    stored: HouseView,
    plan: Section<HousePlan>,
    unsupported: Boolean,
    mayChange: Boolean,
): PlanShown {
    val data = plan.data
    return when {
        unsupported -> PlanShown(HouseView.LIST, toggle = false)
        data != null && (data.areas.isNotEmpty() || data.places.isNotEmpty()) -> PlanShown(stored, toggle = true)
        data != null && mayChange -> PlanShown(stored, toggle = true)
        data == null && stored == HouseView.PLAN -> PlanShown(HouseView.PLAN, toggle = true)
        else -> PlanShown(HouseView.LIST, toggle = false)
    }
}
