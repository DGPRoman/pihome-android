package io.github.dgproman.pihome.ui

import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.dgproman.pihome.FakeHubs
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.failure
import io.github.dgproman.pihome.hub.HousePlan
import io.github.dgproman.pihome.hub.HubErrorKind
import io.github.dgproman.pihome.hub.PlanArea
import io.github.dgproman.pihome.hub.PlanPlace
import io.github.dgproman.pihome.hub.Reading
import io.github.dgproman.pihome.hub.Relay
import io.github.dgproman.pihome.hub.Sensor
import io.github.dgproman.pihome.plan.Editor
import io.github.dgproman.pihome.plan.PlaceKey
import io.github.dgproman.pihome.plan.PlanEditorViewModel
import io.github.dgproman.pihome.session.HOME
import io.github.dgproman.pihome.ui.screens.PlanEditorScreen
import io.github.dgproman.pihome.ui.theme.PihomeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Drawing the plan, in both languages. */
@OptIn(ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
class PlanEditorTest(
    qualifiers: String,
) {
    @get:Rule(order = 0)
    val config = Qualifiers(qualifiers)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val kitchen = PlanArea("kitchen", "Kitchen", 0, 0, 6, 4)
    private var onHub = HousePlan(3, 16, 12, listOf(kitchen), emptyList())
    private val hubs =
        FakeHubs().apply {
            plan = { onHub }
            setPlan = { plan ->
                if (plan.revision != onHub.revision) throw failure(HubErrorKind.CONFLICT)
                onHub = plan.copy(revision = plan.revision + 1)
                onHub
            }
        }
    private var backs = 0
    private lateinit var model: PlanEditorViewModel

    private fun show() {
        model = PlanEditorViewModel(hubs.at(HOME.address, HOME.token), onRefused = {}, onForbidden = {})
        compose.setContent { PihomeTheme { PlanEditorScreen(model, onBack = { backs++ }) } }
        compose.waitForIdle()
    }

    private fun text(
        @StringRes id: Int,
        vararg args: Any,
    ): String = compose.activity.getString(id, *args)

    private fun area(
        label: String,
        @StringRes kind: Int,
    ) = compose.onNode(hasContentDescription(text(R.string.plan_area_description, label, text(kind))))

    private fun kitchenNode() = area("Kitchen", R.string.area_kitchen)

    private fun button(
        @StringRes id: Int,
    ) = compose.onNode((hasText(text(id)) or hasContentDescription(text(id))) and hasClickAction() and !hasAnyAncestor(isDialog()))

    private fun inDialog(
        @StringRes id: Int,
    ) = compose.onNode(hasText(text(id)) and hasClickAction() and hasAnyAncestor(isDialog()))

    private val drawn get() = (model.state.value as Editor.Editing).draft

    private fun stepper(
        @StringRes id: Int,
    ) = compose.onNode(hasContentDescription(text(id)) and hasClickAction() and hasAnyAncestor(isDialog()))

    private fun openSize() {
        compose.onNodeWithContentDescription(text(R.string.plan_more)).performClick()
        compose.onNode(hasText(text(R.string.plan_size)) and hasClickAction()).performClick()
    }

    private fun SemanticsNodeInteraction.cell(cells: Int): Float = fetchSemanticsNode().size.width.toFloat() / cells

    private fun SemanticsNodeInteraction.customAction(
        @StringRes id: Int,
    ) {
        val actions = fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val action = actions.first { it.label == text(id) }
        compose.runOnIdle { action.action() }
        compose.waitForIdle()
    }

    @Test
    fun `a new area is named and given a kind, and a name still the kind's follows the kind`() {
        show()
        button(R.string.plan_add_area).performScrollTo().performClick()

        val name = compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))
        name.assertTextEquals(text(R.string.area_label), text(R.string.area_room))
        inDialog(R.string.area_garage).performScrollTo().performClick()
        name.assertTextEquals(text(R.string.area_label), text(R.string.area_garage))

        name.performTextReplacement("  ")
        inDialog(R.string.dismiss).assertIsNotEnabled()
        name.performTextReplacement("Pantry")
        inDialog(R.string.area_kitchen).performScrollTo().performClick()
        name.assertTextEquals(text(R.string.area_label), "Pantry")
        inDialog(R.string.dismiss).performClick()

        area("Pantry", R.string.area_kitchen).assertIsSelected()
        assertEquals("kitchen", drawn.areas.last().kind)
    }

    @Test
    fun `an area is chosen, moved and resized without dragging, by buttons or a screen reader`() {
        show()
        kitchenNode().performSemanticsAction(SemanticsActions.OnClick)
        kitchenNode().assertIsSelected()

        button(R.string.plan_move_right).performScrollTo().performClick()
        button(R.string.plan_move_down).performScrollTo().performClick()
        button(R.string.plan_wider).performScrollTo().performClick()
        assertEquals(listOf(1, 1, 7, 4), drawn.areas[0].let { listOf(it.x, it.y, it.width, it.height) })

        kitchenNode().customAction(R.string.plan_move_left)
        kitchenNode().customAction(R.string.plan_shorter)
        assertEquals(listOf(0, 1, 7, 3), drawn.areas[0].let { listOf(it.x, it.y, it.width, it.height) })
    }

    @Test
    fun `dragging an area moves it by whole cells`() {
        show()
        val node = kitchenNode()
        val cell = node.cell(6)

        node.performTouchInput {
            down(center)
            moveBy(Offset(3 * cell, 0f))
            up()
        }

        assertEquals(3 to 0, drawn.areas[0].let { it.x to it.y })
        node.assertIsSelected()
    }

    @Test
    fun `dragging the chosen area's corner resizes it`() {
        show()
        val node = kitchenNode()
        node.performSemanticsAction(SemanticsActions.OnClick)
        val cell = node.cell(6)

        node.performTouchInput {
            down(Offset(width.toFloat(), height.toFloat()))
            moveBy(Offset(2 * cell, cell))
            up()
        }

        assertEquals(listOf(0, 0, 8, 5), drawn.areas[0].let { listOf(it.x, it.y, it.width, it.height) })
    }

    @Test
    fun `a deleted area comes back with undo`() {
        show()
        kitchenNode().performSemanticsAction(SemanticsActions.OnClick)
        button(R.string.plan_delete_area).performScrollTo().performClick()
        compose
            .onAllNodes(hasContentDescription(text(R.string.plan_area_description, "Kitchen", text(R.string.area_kitchen))))
            .assertCountEquals(0)

        compose.onNodeWithContentDescription(text(R.string.plan_undo)).performClick()
        kitchenNode().assertExists()
        assertFalse(drawn.dirty)
    }

    @Test
    fun `a plan with nothing changed cannot be saved, and a changed one is saved and left`() {
        show()
        button(R.string.plan_save).assertIsNotEnabled()

        kitchenNode().customAction(R.string.plan_move_right)
        button(R.string.plan_save).assertIsEnabled().performClick()
        compose.waitForIdle()

        assertEquals(1, onHub.areas[0].x)
        assertEquals(1, backs)
    }

    @Test
    fun `leaving with changes asks first, by the system's back or the bar's`() {
        show()
        kitchenNode().customAction(R.string.plan_move_right)

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNode(hasText(text(R.string.plan_discard_title))).assertIsDisplayed()
        inDialog(R.string.plan_keep_editing).performClick()
        assertEquals(0, backs)

        compose.onNodeWithContentDescription(text(R.string.navigate_up)).performClick()
        inDialog(R.string.plan_discard).performClick()
        assertEquals(1, backs)
    }

    @Test
    fun `leaving with nothing changed just leaves`() {
        show()
        compose.onNodeWithContentDescription(text(R.string.navigate_up)).performClick()

        assertEquals(1, backs)
        compose.onAllNodes(hasText(text(R.string.plan_discard_title))).assertCountEquals(0)
    }

    @Test
    fun `a plan saved elsewhere meanwhile asks whose stays`() {
        show()
        kitchenNode().customAction(R.string.plan_move_right)
        onHub = onHub.copy(revision = 4, areas = listOf(kitchen.copy(label = "Their kitchen")))

        button(R.string.plan_save).performClick()
        compose.onNode(hasText(text(R.string.plan_conflict_title))).assertIsDisplayed()
        inDialog(R.string.plan_keep_editing).performClick()
        assertEquals(0, backs)

        button(R.string.plan_save).performClick()
        inDialog(R.string.plan_save_anyway).performClick()
        compose.waitForIdle()

        assertEquals(1, backs)
        assertEquals("Kitchen", onHub.areas[0].label)
        assertEquals(5L, onHub.revision)
    }

    private val porch = PlaceKey(PlanPlace.RELAY, "porch")

    private fun showWithDevices() {
        hubs.relays = { listOf(Relay("porch", "Porch", on = false)) }
        hubs.sensors = { listOf(Sensor("yard", "Yard", false, 300.0, null, Reading.Never, Reading.Never, Reading.Never)) }
        show()
    }

    private fun chip(label: String) = compose.onNode(hasText(label) and hasClickAction())

    private fun marker(label: String) = compose.onNode(hasContentDescription(label))

    /** Where the middle of cell [x], [y] of the plan is, in the root's pixels. */
    private fun cellMiddle(
        x: Int,
        y: Int,
    ): Offset {
        val kitchen = kitchenNode().fetchSemanticsNode().boundsInRoot
        val cell = kitchen.width / 6
        return Offset(kitchen.left + (x + 0.5f) * cell, kitchen.top + (y + 0.5f) * cell)
    }

    @Test
    fun `a relay tapped in the tray goes near the chosen area's middle, is chosen, and taken off goes back`() {
        showWithDevices()
        kitchenNode().performSemanticsAction(SemanticsActions.OnClick)
        chip("Porch").performScrollTo().performClick()

        assertEquals(PlanPlace(PlanPlace.RELAY, "porch", 2.5 / 16, 1.5 / 12), drawn.place(porch))
        marker("Porch").assertIsSelected()
        compose.onAllNodes(hasText("Porch") and hasClickAction()).assertCountEquals(0)

        button(R.string.plan_unplace).performScrollTo().performClick()
        assertNull(drawn.place(porch))
        compose.onAllNodes(hasContentDescription("Porch")).assertCountEquals(0)
        chip("Porch").assertExists()
    }

    @Test
    fun `a relay held and dragged from the tray goes where it is let go`() {
        showWithDevices()
        val chip = chip("Porch").performScrollTo()
        val from = chip.fetchSemanticsNode().boundsInRoot
        val to = cellMiddle(1, 1) - from.topLeft

        chip.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo((center + to) / 2f)
            moveTo(to)
            up()
        }
        compose.waitForIdle()

        assertEquals(PlanPlace(PlanPlace.RELAY, "porch", 1.5 / 16, 1.5 / 12), drawn.place(porch))
        marker("Porch").assertIsSelected()
    }

    @Test
    fun `a relay held and let go without moving goes nowhere`() {
        showWithDevices()
        chip("Porch").performScrollTo().performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            up()
        }
        compose.waitForIdle()

        assertTrue(drawn.places.isEmpty())
        chip("Porch").assertExists()
    }

    @Test
    fun `a relay on the plan is moved by buttons, a screen reader, or dragging, and dragged off it goes`() {
        showWithDevices()
        chip("Porch").performScrollTo().performClick()
        // Near the middle of the plan: cell 7, 5.
        assertEquals(PlanPlace(PlanPlace.RELAY, "porch", 7.5 / 16, 5.5 / 12), drawn.place(porch))

        button(R.string.plan_move_right).performScrollTo().performClick()
        button(R.string.plan_move_down).performScrollTo().performClick()
        marker("Porch").customAction(R.string.plan_move_left)
        marker("Porch").customAction(R.string.plan_move_left)
        assertEquals(PlanPlace(PlanPlace.RELAY, "porch", 6.5 / 16, 6.5 / 12), drawn.place(porch))

        val cell = kitchenNode().cell(6)
        marker("Porch").performTouchInput {
            down(Offset(centerX, 24.dp.toPx()))
            moveBy(Offset(2 * cell, 0f))
            up()
        }
        assertEquals(PlanPlace(PlanPlace.RELAY, "porch", 8.5 / 16, 6.5 / 12), drawn.place(porch))

        marker("Porch").performTouchInput {
            down(Offset(centerX, 24.dp.toPx()))
            moveBy(Offset(-40 * cell, 0f))
            up()
        }
        assertNull(drawn.place(porch))
        chip("Porch").assertExists()

        compose.onNodeWithContentDescription(text(R.string.plan_undo)).performClick()
        marker("Porch").customAction(R.string.plan_unplace)
        assertNull(drawn.place(porch))
    }

    @Test
    fun `the plan's size steps by a cell, never past an area, and cancelling keeps it`() {
        show()
        openSize()
        repeat(10) { stepper(R.string.plan_fewer_columns).performClick() }
        // The kitchen is six columns wide.
        stepper(R.string.plan_fewer_columns).assertIsNotEnabled()
        compose
            .onNode(hasText(compose.activity.resources.getQuantityString(R.plurals.plan_columns, 6, 6)) and hasAnyAncestor(isDialog()))
            .assertExists()
        stepper(R.string.plan_more_rows).performClick()
        inDialog(R.string.dismiss).performClick()
        assertEquals(6 to 13, drawn.columns to drawn.rows)

        openSize()
        stepper(R.string.plan_more_columns).performClick()
        inDialog(R.string.cancel).performClick()
        assertEquals(6 to 13, drawn.columns to drawn.rows)

        compose.onNodeWithContentDescription(text(R.string.plan_undo)).performClick()
        assertEquals(16 to 12, drawn.columns to drawn.rows)
        assertFalse(drawn.dirty)
    }

    @Test
    fun `the plan's size stops at the hub's bounds`() {
        onHub = onHub.copy(columns = 64, rows = 4, areas = emptyList())
        show()
        openSize()
        stepper(R.string.plan_more_columns).assertIsNotEnabled()
        stepper(R.string.plan_fewer_rows).assertIsNotEnabled()
        stepper(R.string.plan_fewer_columns).assertIsEnabled()
        stepper(R.string.plan_more_rows).assertIsEnabled()
    }

    private fun sizeDialogScrolls() {
        openSize()
        stepper(R.string.plan_more_rows).performScrollTo().assertIsDisplayed()
        inDialog(R.string.dismiss).assertIsDisplayed()
        inDialog(R.string.cancel).assertIsDisplayed()
    }

    private fun planStaysInItsSpace() {
        onHub = onHub.copy(areas = listOf(PlanArea("yard", "Yard", 0, 0, 16, 12), kitchen))
        show()

        val plan = area("Yard", R.string.area_yard).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val add = button(R.string.plan_add_area).fetchSemanticsNode().boundsInRoot
        assertTrue(plan.top >= 0f && plan.left >= 0f && plan.bottom <= root.bottom && plan.right <= root.right)
        assertFalse(plan.overlaps(add))
    }

    @Test
    fun `at twice the text size, on a tablet held sideways, the plan stays in its space and its size can be set`() {
        RuntimeEnvironment.setQualifiers("+w1280dp-h800dp-land")
        RuntimeEnvironment.setFontScale(2f)
        planStaysInItsSpace()
        sizeDialogScrolls()
    }

    // Upright only: Robolectric never settles with a text field in a dialog held sideways.
    @Test
    fun `at twice the text size, upright, the plan stays in its space and the dialogs scroll`() {
        RuntimeEnvironment.setFontScale(2f)
        planStaysInItsSpace()

        button(R.string.plan_add_area).performScrollTo().performClick()
        inDialog(R.string.area_other).performScrollTo().assertIsDisplayed()
        inDialog(R.string.dismiss).assertIsDisplayed()
        inDialog(R.string.cancel).performClick()
        sizeDialogScrolls()
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun languages(): List<Array<Any>> = listOf(arrayOf("en"), arrayOf("uk"))
    }
}
