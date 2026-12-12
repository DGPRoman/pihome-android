package io.github.dgproman.pihome.ui

import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.LayoutDirection
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.house.House
import io.github.dgproman.pihome.house.HouseView
import io.github.dgproman.pihome.house.RelayRow
import io.github.dgproman.pihome.house.Section
import io.github.dgproman.pihome.house.effectiveView
import io.github.dgproman.pihome.hub.AutomationRule
import io.github.dgproman.pihome.hub.HousePlan
import io.github.dgproman.pihome.hub.HubErrorKind
import io.github.dgproman.pihome.hub.PlanArea
import io.github.dgproman.pihome.hub.PlanPlace
import io.github.dgproman.pihome.hub.Reading
import io.github.dgproman.pihome.hub.Relay
import io.github.dgproman.pihome.hub.Sensor
import io.github.dgproman.pihome.ui.plan.PULSE_TAG
import io.github.dgproman.pihome.ui.screens.HouseContent
import io.github.dgproman.pihome.ui.theme.PihomeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The house as a plan, in both languages. */
@OptIn(ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
class PlanViewTest(
    qualifiers: String,
    /** 21.5, as this language writes it. */
    private val twentyOneAndAHalf: String,
) {
    @get:Rule(order = 0)
    val config = Qualifiers(qualifiers)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val now = Instant.parse("2026-10-05T12:00:00Z")
    private val porch = Relay("porch", "Porch light", on = false, automatic = true)
    private val gate = Relay("gate", "Gate light", on = true)
    private val shed = Relay("shed", "Shed light", on = false)
    private val yard =
        Sensor(
            id = "yard",
            label = "Yard",
            stale = false,
            staleAfterSeconds = 300.0,
            lastSeen = now.minusSeconds(40),
            motion = Reading.Value(false, now.minusSeconds(40)),
            temperature = Reading.Value(21.5, now.minusSeconds(40)),
            humidity = Reading.Unsupported,
        )
    private val attic =
        Sensor(
            "attic",
            "Attic",
            stale = false,
            staleAfterSeconds = 300.0,
            lastSeen = null,
            Reading.Never,
            Reading.Never,
            Reading.Unsupported,
        )

    private val plan =
        HousePlan(
            revision = 3,
            columns = 16,
            rows = 12,
            areas =
                listOf(
                    PlanArea("kitchen", "Kitchen", 0, 0, 6, 4),
                    PlanArea("sauna", "Sauna", 6, 0, 4, 4),
                    PlanArea("other", "Closet", 15, 11, 1, 1),
                ),
            places =
                listOf(
                    // One cell apart.
                    PlanPlace(PlanPlace.RELAY, "porch", 2.5 / 16, 6.5 / 12),
                    PlanPlace(PlanPlace.RELAY, "gate", 3.5 / 16, 6.5 / 12),
                    PlanPlace(PlanPlace.SENSOR, "yard", 10.5 / 16, 6.5 / 12),
                    PlanPlace(PlanPlace.RELAY, "gone", 0.5, 0.5),
                ),
        )

    private val everything =
        House(
            relays = Section(listOf(RelayRow(porch), RelayRow(gate), RelayRow(shed)), now),
            sensors = Section(listOf(yard, attic), now),
            devices = Section(emptyList(), now),
            rules = Section(emptyList<AutomationRule>(), now),
            plan = Section(plan, now),
        )

    private fun text(
        @StringRes id: Int,
        vararg args: Any,
    ): String = compose.activity.getString(id, *args)

    private val presses = mutableListOf<String>()
    private val views = mutableListOf<HouseView>()
    private var edits = 0

    private fun show(
        house: House,
        stored: HouseView = HouseView.PLAN,
        mayChange: Boolean = true,
    ) {
        compose.setContent { PihomeTheme { Content(house, stored, mayChange) } }
    }

    @Composable
    private fun Content(
        house: House,
        stored: HouseView = HouseView.PLAN,
        mayChange: Boolean = true,
    ) {
        val shown = effectiveView(stored, house.plan, house.planUnsupported, mayChange)
        HouseContent(
            house = house,
            mayChange = mayChange,
            zone = ZoneOffset.UTC,
            onSet = { id, on -> presses += "$id $on" },
            onAutomatic = { id, automatic -> presses += "$id automatic $automatic" },
            onAllOff = {},
            onRetry = {},
            onPull = {},
            onAccount = {},
            view = shown.view,
            toggle = shown.toggle,
            onView = { views += it },
            onEdit = if (mayChange) ({ edits++ }) else null,
        )
    }

    private fun seen(text: String) {
        compose.onNode(hasText(text)).performScrollTo().assertIsDisplayed()
    }

    private fun marker(label: String) = compose.onNode(hasText(label) and hasClickAction() and !hasAnyAncestor(isDialog()))

    private fun sensor(label: String) = compose.onNode(hasText(label) and !hasClickAction())

    private fun relays(vararg rows: RelayRow) = everything.copy(relays = Section(rows.toList(), now))

    private fun sensors(vararg sensors: Sensor) = everything.copy(sensors = Section(sensors.toList(), now))

    @Test
    fun `the areas are drawn with their labels, and one too small to read is still named`() {
        show(everything)

        seen("Kitchen")
        seen("Sauna")
        compose.onNode(hasContentDescription("Closet")).assertExists()
    }

    @Test
    fun `a relay on the plan is its own switch`() {
        show(everything)

        marker(porch.label).performScrollTo().performClick()
        marker(gate.label)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .performClick()

        assertEquals(listOf("porch true", "gate false"), presses)
    }

    @Test
    fun `holding a relay on the plan opens its settings, and turning automation off asks first`() {
        show(everything)

        marker(porch.label).performScrollTo().performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText(text(R.string.timer_title)).assertIsDisplayed()
        compose.onNode(isToggleable() and hasText(text(R.string.automation_title))).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.automation_off_title, porch.label)).assertIsDisplayed()
        assertEquals(emptyList<String>(), presses)

        compose.onNode(hasText(text(R.string.automation_turn_off)) and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("porch automatic false"), presses)
    }

    @Test
    fun `a viewer sees the relays unavailable, why, and still hears when a timer ends`() {
        val ends = now.plusSeconds(600)
        show(relays(RelayRow(porch.copy(on = true, timerEndsAt = ends)), RelayRow(gate)), mayChange = false)

        seen(text(R.string.read_only))
        val locale = compose.activity.resources.configuration.locales[0]
        val time =
            DateTimeFormatter
                .ofLocalizedTime(FormatStyle.SHORT)
                .withLocale(locale)
                .withZone(ZoneOffset.UTC)
                .format(ends)
        marker(porch.label)
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text(R.string.relay_hold_off, time)))
    }

    @Test
    fun `a relay with a press under way takes no other`() {
        show(relays(RelayRow(porch.copy(on = true), pending = true), RelayRow(gate)))

        marker(porch.label)
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        marker(gate.label).assertIsEnabled()
    }

    @Test
    fun `a refused press on the plan is said above it, with the relay's name`() {
        show(relays(RelayRow(porch, failure = HubErrorKind.OFFLINE), RelayRow(gate)))

        seen(text(R.string.tile_label_with_state, porch.label, text(R.string.error_offline)))
    }

    @Test
    fun `a sensor on the plan shows its value, and motion to a screen reader`() {
        show(sensors(yard.copy(motion = Reading.Value(true, now.minusSeconds(10)))))

        sensor(yard.label)
            .performScrollTo()
            .assert(hasText(text(R.string.temperature_value, twentyOneAndAHalf)))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    text(R.string.tile_label_with_state, text(R.string.motion), text(R.string.motion_detected)),
                ),
            )
    }

    @Test
    fun `a sensor whose every reading is stale says so`() {
        val old = now.minusSeconds(3_600)
        show(sensors(yard.copy(motion = Reading.Value(false, old), temperature = Reading.Value(21.5, old))))
        sensor(yard.label).performScrollTo().assert(hasText(text(R.string.stale)))
    }

    @Test
    fun `a sensor whose readings have no time is not called stale`() {
        show(sensors(yard.copy(motion = Reading.Value(false, null), temperature = Reading.Value(21.5, null))))

        sensor(yard.label).performScrollTo().assert(!hasText(text(R.string.stale)) and !hasText(text(R.string.never_reported)))
    }

    /** A few frames of a clock that does not move by itself, and whatever they set off. */
    private fun settle() {
        repeat(2) {
            compose.mainClock.advanceTimeBy(100)
            compose.waitForIdle()
        }
    }

    @Test
    fun `motion already known when the plan opens does not pulse, and new motion does`() {
        compose.mainClock.autoAdvance = false
        val moved = yard.copy(motion = Reading.Value(true, now.minusSeconds(5)), lastMotionAt = now.minusSeconds(5))
        var house by mutableStateOf(sensors(moved))
        compose.setContent { PihomeTheme { Content(house) } }
        settle()
        compose.onAllNodesWithTag(PULSE_TAG, useUnmergedTree = true).assertCountEquals(0)

        house = sensors(moved.copy(lastMotionAt = now))
        settle()
        compose.onAllNodesWithTag(PULSE_TAG, useUnmergedTree = true).assertCountEquals(1)

        compose.mainClock.advanceTimeBy(5_000)
        settle()
        compose.onAllNodesWithTag(PULSE_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `what the plan does not place is under it, and switched from there`() {
        show(everything)

        seen(text(R.string.plan_not_on_plan))
        compose.onNode(hasText(shed.label, substring = true) and hasClickAction()).performScrollTo().performClick()
        seen(attic.label)

        assertEquals(listOf("shed true"), presses)
    }

    @Test
    fun `sensors that failed to be read are said under the plan, with a way to try again`() {
        show(everything.copy(sensors = Section(failure = HubErrorKind.OFFLINE)))

        seen(text(R.string.plan_not_on_plan))
        seen(text(R.string.error_offline) + " " + text(R.string.showing_last))
        compose.onNode(hasText(text(R.string.try_again)) and hasClickAction()).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(shed.label, substring = true) and hasClickAction()).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `sensors still being read are said under the plan`() {
        show(everything.copy(sensors = Section()))

        seen(text(R.string.sensors_loading))
    }

    @Test
    fun `the toggle offers the list, and asks for it`() {
        show(everything)

        compose.onNodeWithContentDescription(text(R.string.house_show_list)).performClick()

        assertEquals(listOf(HouseView.LIST), views)
    }

    @Test
    fun `the list offers the plan when there is one`() {
        show(everything, stored = HouseView.LIST)

        seen(text(R.string.relays_title))
        compose.onNodeWithContentDescription(text(R.string.house_show_plan)).performClick()

        assertEquals(listOf(HouseView.PLAN), views)
    }

    @Test
    fun `an empty plan shows a viewer the list and offers no plan`() {
        show(everything.copy(plan = Section(plan.copy(areas = emptyList(), places = emptyList()), now)), mayChange = false)

        seen(text(R.string.relays_title))
        compose.onAllNodes(hasContentDescription(text(R.string.house_show_plan))).assertCountEquals(0)
        compose.onAllNodes(hasContentDescription(text(R.string.house_show_list))).assertCountEquals(0)
    }

    @Test
    fun `an empty plan offers one who may change the house to draw it`() {
        show(everything.copy(plan = Section(plan.copy(areas = emptyList(), places = emptyList()), now)))

        seen(text(R.string.plan_empty))
        compose.onNode(hasText(text(R.string.plan_draw)) and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithContentDescription(text(R.string.house_show_list)).assertExists()

        assertEquals(1, edits)
    }

    @Test
    fun `the plan offers its editor only to one who may change the house`() {
        var mayChange by mutableStateOf(true)
        var stored by mutableStateOf(HouseView.PLAN)
        compose.setContent { PihomeTheme { Content(everything, stored, mayChange) } }
        compose.onNodeWithContentDescription(text(R.string.plan_edit)).performClick()
        assertEquals(1, edits)

        mayChange = false
        compose.waitForIdle()
        compose.onAllNodes(hasContentDescription(text(R.string.plan_edit))).assertCountEquals(0)

        mayChange = true
        stored = HouseView.LIST
        compose.waitForIdle()
        compose.onAllNodes(hasContentDescription(text(R.string.plan_edit))).assertCountEquals(0)
    }

    @Test
    fun `a hub with no plan shows the list and offers no plan`() {
        show(everything.copy(plan = Section(), planUnsupported = true))

        seen(text(R.string.relays_title))
        compose.onAllNodes(hasContentDescription(text(R.string.house_show_plan))).assertCountEquals(0)
    }

    @Test
    fun `a plan that failed to be read says why, and offers to try again`() {
        show(everything.copy(plan = Section(failure = HubErrorKind.OFFLINE)))

        seen(text(R.string.error_offline))
        compose.onNode(hasText(text(R.string.try_again)) and hasClickAction()).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.house_show_list)).assertExists()
    }

    @Test
    fun `at twice the text size, on a tablet held sideways, everything can still be reached`() {
        RuntimeEnvironment.setQualifiers("+w1280dp-h800dp-land")
        RuntimeEnvironment.setFontScale(2f)
        show(everything)

        marker(gate.label).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(shed.label, substring = true) and hasClickAction()).performScrollTo().assertIsDisplayed()
        seen(text(R.string.rules_title))
    }

    @Test
    fun `the plan is not mirrored right to left`() {
        var direction by mutableStateOf(LayoutDirection.Ltr)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) { PihomeTheme { Content(everything) } }
        }
        val ltr = marker(porch.label).fetchSemanticsNode().boundsInRoot.left

        direction = LayoutDirection.Rtl
        compose.waitForIdle()

        assertEquals(ltr, marker(porch.label).fetchSemanticsNode().boundsInRoot.left)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun languages(): List<Array<Any>> =
            listOf(
                arrayOf("en", "21.5"),
                arrayOf("uk", "21,5"),
            )
    }
}
