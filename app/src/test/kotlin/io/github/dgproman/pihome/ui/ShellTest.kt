package io.github.dgproman.pihome.ui

import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import io.github.dgproman.pihome.AppGraph
import io.github.dgproman.pihome.FakeHubs
import io.github.dgproman.pihome.FakeLightsChoices
import io.github.dgproman.pihome.FakeLocalNetwork
import io.github.dgproman.pihome.FakeShortcutShelf
import io.github.dgproman.pihome.FakeTileChoices
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.TestClock
import io.github.dgproman.pihome.house.HouseView
import io.github.dgproman.pihome.house.HouseViewChoice
import io.github.dgproman.pihome.house.MemoryHouseViewChoices
import io.github.dgproman.pihome.hub.HousePlan
import io.github.dgproman.pihome.hub.PlanArea
import io.github.dgproman.pihome.hub.PlanPlace
import io.github.dgproman.pihome.hub.Relay
import io.github.dgproman.pihome.hub.Role
import io.github.dgproman.pihome.session.FakeCipher
import io.github.dgproman.pihome.session.Gate
import io.github.dgproman.pihome.session.HOME
import io.github.dgproman.pihome.session.SessionStore
import io.github.dgproman.pihome.session.sessionData
import io.github.dgproman.pihome.ui.theme.PihomeTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What the shell says, in one language, for the tests to look for. */
data class Words(
    val notConnected: String,
    val house: String,
    /** What the house says when the hub has no relays, as the fake hub has none. */
    val noRelays: String,
    val account: String,
    val hub: String,
    val signOut: String,
    val operator: String,
    val back: String,
    val ended: String,
    val ok: String,
    val relays: String,
    val showPlan: String,
    val showList: String,
)

private val ENGLISH =
    Words(
        notConnected = "Not connected to a hub yet",
        house = "House",
        noRelays = "No relays are set up on the hub.",
        account = "Account",
        hub = "Hub",
        signOut = "Sign out",
        operator = "Operator",
        back = "Back",
        ended = "Your session has ended",
        ok = "OK",
        relays = "Relays",
        showPlan = "Show the plan",
        showList = "Show the list",
    )

private val UKRAINIAN =
    Words(
        notConnected = "Ще не підключено до хаба",
        house = "Будинок",
        noRelays = "На хабі не налаштовано жодного реле.",
        account = "Акаунт",
        hub = "Хаб",
        signOut = "Вийти",
        operator = "Оператор",
        back = "Назад",
        ended = "Сеанс завершено",
        ok = "Зрозуміло",
        relays = "Реле",
        showPlan = "Показати план",
        showList = "Показати список",
    )

/** Sets the device configuration before the activity under test is made. */
class Qualifiers(
    private val qualifiers: String,
) : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement =
        object : Statement() {
            override fun evaluate() {
                RuntimeEnvironment.setQualifiers(qualifiers)
                base.evaluate()
            }
        }
}

/** Every state of the shell, in both languages and both themes. */
@OptIn(ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
class ShellTest(
    private val qualifiers: String,
    private val words: Words,
) {
    @get:Rule(order = 0)
    val config = Qualifiers(qualifiers)

    @get:Rule(order = 1)
    val folder = TemporaryFolder()

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store by lazy { SessionStore(folder.sessionData(), FakeCipher()) }
    private val hubs = FakeHubs()
    private val shelf = FakeShortcutShelf()
    private val night get() = "night" in qualifiers

    @After
    fun stop() {
        scope.cancel()
    }

    private val houseViews = MemoryHouseViewChoices()

    /** Bumped to throw away everything the screens remember, as a new process would. */
    private var generation by mutableIntStateOf(0)

    private fun show() {
        val graph =
            AppGraph(
                store,
                scope,
                hubs,
                FakeLocalNetwork(),
                TestClock(),
                FakeTileChoices(),
                FakeLightsChoices(),
                shortcutShelf = shelf,
                houseViews = houseViews,
            )
        var surface = Color.Unspecified
        compose.setContent {
            PihomeTheme {
                surface = MaterialTheme.colorScheme.surface
                key(generation) { PihomeApp(graph, version = "0.1.0") }
            }
        }
        compose.waitForIdle()
        assertEquals(if (night) Color(0xFF14161A) else Color(0xFFFFFFFF), surface)
        this.graph = graph
    }

    private lateinit var graph: AppGraph

    private fun waitFor(text: String) {
        compose.waitUntilAtLeastOneExists(hasText(text, substring = true), timeoutMillis = 5_000)
    }

    @Test
    fun `a phone that is not signed in is told how to connect`() {
        show()

        waitFor(words.notConnected)
        compose.onNodeWithText(words.notConnected).assertIsDisplayed()
    }

    @Test
    fun `the launcher offers the relays the house shows, until the phone signs out`() {
        hubs.relays = { listOf(Relay("porch", "Porch light", on = false)) }
        runBlocking { store.save(HOME) }
        show()

        waitFor("Porch light")
        assertEquals(listOf("porch"), shelf.shown.map { it.relayId })

        compose.onNodeWithContentDescription(words.account).performClick()
        compose.onNodeWithText(words.signOut).performScrollTo().performClick()
        waitFor(words.notConnected)
        compose.waitUntil(timeoutMillis = 5_000) { shelf.shown.isEmpty() }
    }

    @Test
    fun `a signed-in phone sees the house, then its account, and can sign out`() {
        runBlocking { store.save(HOME) }
        show()

        waitFor(words.house)
        waitFor(words.noRelays)

        compose.onNodeWithContentDescription(words.account).performClick()
        waitFor(words.hub)
        compose.onNodeWithText(HOME.address.origin).assertIsDisplayed()
        compose.onNodeWithText(HOME.session.username).assertIsDisplayed()
        compose.onNodeWithText(words.operator).assertIsDisplayed()
        compose.onNodeWithText("0.1.0").assertIsDisplayed()

        compose.onNodeWithText(words.signOut).performScrollTo().performClick()
        waitFor(words.notConnected)
        assertNull(runBlocking { store.read() })
        compose.waitUntil(timeoutMillis = 5_000) { "logout ${HOME.address}" in hubs.calls }
    }

    @Test
    fun `back from the account, by the bar or by the system, is the house`() {
        runBlocking { store.save(HOME) }
        show()
        waitFor(words.house)

        compose.onNodeWithContentDescription(words.account).performClick()
        waitFor(words.signOut)
        compose.onNodeWithContentDescription(words.back).performClick()
        waitFor(words.noRelays)

        compose.onNodeWithContentDescription(words.account).performClick()
        waitFor(words.signOut)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor(words.noRelays)
    }

    @Test
    fun `a session the hub refused is explained, then the phone is signed out`() {
        runBlocking { store.save(HOME) }
        show()
        waitFor(words.house)

        graph.gate.refused(HOME.token)
        waitFor(words.ended)

        compose.onNodeWithText(words.ok).performClick()
        waitFor(words.notConnected)
    }

    private val drawn =
        HousePlan(1, 16, 12, listOf(PlanArea("room", "Kitchen", 0, 0, 6, 4)), listOf(PlanPlace(PlanPlace.RELAY, "porch", 0.5, 0.5)))

    private fun houseWithAPlan() {
        hubs.relays = { listOf(Relay("porch", "Porch light", on = false)) }
        hubs.plan = { drawn }
        runBlocking { store.save(HOME) }
    }

    private fun showsTheList() {
        waitFor(words.relays)
        compose.onAllNodes(hasText(words.relays)).assertCountEquals(1)
    }

    @Test
    fun `a new install shows the house as a list, and offers the plan`() {
        houseWithAPlan()
        show()

        showsTheList()
        compose.waitUntilAtLeastOneExists(hasContentDescription(words.showPlan), timeoutMillis = 5_000)
    }

    @Test
    fun `the plan, once chosen, is what the house opens on`() {
        houseWithAPlan()
        show()
        compose.waitUntilAtLeastOneExists(hasContentDescription(words.showPlan), timeoutMillis = 5_000)

        compose.onNodeWithContentDescription(words.showPlan).performClick()
        waitFor("Kitchen")
        compose.runOnUiThread { generation++ }

        waitFor("Kitchen")
        compose.onNodeWithContentDescription(words.showList).assertIsDisplayed()
        compose.onAllNodes(hasText(words.relays)).assertCountEquals(0)
    }

    @Test
    fun `the plan chosen on another hub is the list on this one`() {
        houseWithAPlan()
        runBlocking { houseViews.choose(HouseViewChoice("http://192.168.1.21:5002", HouseView.PLAN)) }
        show()

        showsTheList()
    }

    private fun text(
        @StringRes id: Int,
        vararg args: Any,
    ): String = compose.activity.getString(id, *args)

    private fun openTheEditor(role: Role) {
        houseWithAPlan()
        runBlocking {
            store.save(HOME.copy(session = HOME.session.copy(role = role)))
            houseViews.choose(HouseViewChoice(HOME.address.origin, HouseView.PLAN))
        }
        show()
        compose.waitUntilAtLeastOneExists(hasContentDescription(text(R.string.plan_edit)), timeoutMillis = 5_000)
        compose.onNodeWithContentDescription(text(R.string.plan_edit)).performClick()
        waitFor(text(R.string.plan_editor_title))
    }

    /** The hub now says this account has [role], and the gate has heard it. */
    private fun becomes(role: Role) {
        hubs.readSession = { HOME.session.copy(role = role) }
        graph.gate.check()
        // The session is saved off the main thread, so this waits in real time.
        val until = System.nanoTime() + 5_000_000_000
        while ((graph.gate.state.value as? Gate.SignedIn)?.saved?.session?.role != role) {
            check(System.nanoTime() < until) { "the gate never heard of $role" }
            Thread.sleep(20)
            compose.waitForIdle()
        }
        compose.waitForIdle()
    }

    @Test
    fun `the plan editor stays for an operator, and goes for a viewer`() {
        openTheEditor(Role.ADMIN)

        becomes(Role.OPERATOR)
        compose.onNodeWithText(text(R.string.plan_editor_title)).assertIsDisplayed()

        becomes(Role.VIEWER)
        waitFor("Kitchen")
        compose.onAllNodes(hasText(text(R.string.plan_editor_title))).assertCountEquals(0)
        compose.onAllNodes(hasContentDescription(text(R.string.plan_edit))).assertCountEquals(0)
    }

    @Test
    fun `a plan saved in the editor is the plan the house shows`() {
        var onHub = drawn
        hubs.setPlan = { plan -> plan.copy(revision = plan.revision + 1).also { onHub = it } }
        openTheEditor(Role.OPERATOR)
        hubs.plan = { onHub }

        val kitchen = text(R.string.plan_area_description, "Kitchen", text(R.string.area_room))
        compose.waitUntilAtLeastOneExists(hasContentDescription(kitchen), timeoutMillis = 5_000)
        compose.onNode(hasContentDescription(kitchen)).performSemanticsAction(SemanticsActions.OnClick)
        compose.onNode(hasText(text(R.string.plan_rename)) and hasClickAction()).performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Pantry")
        compose.onNode(hasText(text(R.string.dismiss)) and hasAnyAncestor(isDialog())).performClick()
        compose.onNode(hasText(text(R.string.plan_save)) and hasClickAction()).performClick()

        waitFor("Pantry")
        compose.onNodeWithContentDescription(text(R.string.plan_edit)).assertIsDisplayed()
        assertEquals("Pantry", onHub.areas[0].label)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configurations(): List<Array<Any>> =
            listOf(
                arrayOf("en", ENGLISH),
                arrayOf("uk", UKRAINIAN),
                arrayOf("en-night", ENGLISH),
                arrayOf("uk-night", UKRAINIAN),
            )
    }
}
