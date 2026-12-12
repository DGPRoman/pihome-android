package io.github.dgproman.pihome.plan

import io.github.dgproman.pihome.FakeHubs
import io.github.dgproman.pihome.MainDispatcherRule
import io.github.dgproman.pihome.failure
import io.github.dgproman.pihome.hub.HousePlan
import io.github.dgproman.pihome.hub.HubErrorKind
import io.github.dgproman.pihome.hub.PlanArea
import io.github.dgproman.pihome.session.HOME
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlanEditorViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val hubs = FakeHubs()
    private var refused = 0
    private var forbidden = 0

    private val kitchen = PlanArea("kitchen", "Kitchen", 0, 0, 6, 4)
    private val read = HousePlan(3, 16, 12, listOf(kitchen), emptyList())

    /** What the hub holds: a save that works changes it, as the hub would. */
    private var onHub = read

    init {
        hubs.plan = { onHub }
        hubs.setPlan = { plan ->
            if (plan.revision != onHub.revision) throw failure(HubErrorKind.CONFLICT)
            onHub = plan.copy(revision = plan.revision + 1)
            onHub
        }
    }

    private fun model() = PlanEditorViewModel(hubs.at(HOME.address, HOME.token), onRefused = { refused++ }, onForbidden = { forbidden++ })

    private val PlanEditorViewModel.editing get() = state.value as Editor.Editing

    /** A model with the plan read and the kitchen moved one cell right. */
    private fun TestScope.changed(): PlanEditorViewModel {
        val model = model()
        advanceUntilIdle()
        model.edit { it.nudge(0, 1, 0) }
        hubs.calls.clear()
        return model
    }

    private val moved = read.copy(areas = listOf(kitchen.copy(x = 1)))

    @Test
    fun `the plan is read once, and drawn over`() =
        runTest {
            val model = model()
            assertEquals(Editor.Loading, model.state.value)
            advanceUntilIdle()

            assertEquals(read, model.editing.draft.base)
            assertFalse(model.editing.maySave)
            assertEquals(listOf("plan"), hubs.calls)
        }

    @Test
    fun `a refused session on reading is one request and one refusal`() =
        runTest {
            hubs.plan = { throw failure(HubErrorKind.UNAUTHORIZED) }
            val model = model()
            advanceUntilIdle()
            model.load()
            advanceUntilIdle()

            assertEquals(Editor.Failed(HubErrorKind.UNAUTHORIZED), model.state.value)
            assertEquals(listOf("plan"), hubs.calls)
            assertEquals(1, refused)
        }

    @Test
    fun `a forbidden read tells the gate, and a hub with no plan says so`() =
        runTest {
            hubs.plan = { throw failure(HubErrorKind.FORBIDDEN) }
            val model = model()
            advanceUntilIdle()
            assertEquals(Editor.Failed(HubErrorKind.FORBIDDEN), model.state.value)
            assertEquals(1, forbidden)

            hubs.plan = { throw failure(HubErrorKind.NOT_FOUND) }
            model.load()
            advanceUntilIdle()
            assertEquals(Editor.Unsupported, model.state.value)

            hubs.plan = { onHub }
            model.load()
            advanceUntilIdle()
            assertEquals(read, model.editing.draft.base)
        }

    @Test
    fun `a save sends the draft over the revision read, once, and is done`() =
        runTest {
            val held = CompletableDeferred<Unit>()
            val model = changed()
            val save = hubs.setPlan
            hubs.setPlan = {
                held.await()
                save(it)
            }

            model.save()
            model.save()
            runCurrent()
            assertTrue(model.editing.saving)
            assertFalse(model.editing.maySave)
            held.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf("set plan 3"), hubs.calls)
            assertEquals(moved.copy(revision = 4), onHub)
            assertTrue(model.saved.value)
        }

    @Test
    fun `a plan with nothing changed is not sent`() =
        runTest {
            val model = model()
            advanceUntilIdle()
            model.edit { it.nudge(0, 1, 0) }
            model.undo()
            model.save()
            advanceUntilIdle()

            assertEquals(listOf("plan"), hubs.calls)
        }

    @Test
    fun `a conflict over the very plan sent is a save`() =
        runTest {
            val model = changed()
            hubs.setPlan = { plan ->
                onHub = plan.copy(revision = 4)
                throw failure(HubErrorKind.CONFLICT)
            }
            model.save()
            advanceUntilIdle()

            assertEquals(listOf("set plan 3", "plan"), hubs.calls)
            assertTrue(model.saved.value)
        }

    @Test
    fun `a conflict over somebody else's plan asks whose stays`() =
        runTest {
            val model = changed()
            onHub = read.copy(revision = 4, areas = listOf(kitchen.copy(label = "Their kitchen")))
            model.save()
            advanceUntilIdle()

            assertTrue(model.editing.conflict)
            assertFalse(model.editing.saving)
            assertFalse(model.saved.value)

            model.keepEditing()
            assertFalse(model.editing.conflict)
            assertTrue(model.editing.draft.dirty)
        }

    @Test
    fun `their plan can be loaded in place of the draft`() =
        runTest {
            val model = changed()
            val theirs = read.copy(revision = 4, areas = listOf(kitchen.copy(label = "Their kitchen")))
            onHub = theirs
            model.save()
            advanceUntilIdle()

            model.loadTheirs()
            advanceUntilIdle()

            assertEquals(theirs, model.editing.draft.base)
            assertFalse(model.editing.draft.dirty)
        }

    @Test
    fun `mine can be saved anyway, over their revision`() =
        runTest {
            val model = changed()
            onHub = read.copy(revision = 4, areas = listOf(kitchen.copy(label = "Their kitchen")))
            model.save()
            advanceUntilIdle()
            hubs.calls.clear()

            model.saveAnyway()
            advanceUntilIdle()

            assertEquals(listOf("plan", "set plan 4"), hubs.calls)
            assertEquals(moved.copy(revision = 5), onHub)
            assertTrue(model.saved.value)
        }

    @Test
    fun `a lost answer with the plan saved is a save`() =
        runTest {
            val model = changed()
            hubs.setPlan = { plan ->
                onHub = plan.copy(revision = 4)
                throw failure(HubErrorKind.TIMEOUT)
            }
            model.save()
            advanceUntilIdle()

            assertTrue(model.saved.value)
        }

    @Test
    fun `a lost answer with the plan as it was is not saved, and can be tried again`() =
        runTest {
            val model = changed()
            val save = hubs.setPlan
            hubs.setPlan = { throw failure(HubErrorKind.TIMEOUT) }
            model.save()
            advanceUntilIdle()

            assertEquals(SaveProblem.NotSaved, model.editing.problem)
            assertFalse(model.editing.saving)
            assertTrue(model.editing.draft.dirty)

            hubs.setPlan = save
            model.retry()
            advanceUntilIdle()
            assertTrue(model.saved.value)
        }

    @Test
    fun `a lost answer that cannot be checked may have been saved, and is checked again, never sent again`() =
        runTest {
            val model = changed()
            hubs.setPlan = { plan ->
                onHub = plan.copy(revision = 4)
                throw failure(HubErrorKind.TIMEOUT)
            }
            hubs.plan = { throw failure(HubErrorKind.OFFLINE) }
            model.save()
            advanceUntilIdle()

            assertEquals(SaveProblem.MaybeSaved(moved), model.editing.problem)
            assertFalse(model.editing.saving)
            assertTrue(model.editing.draft.dirty)

            hubs.plan = { onHub }
            model.retry()
            advanceUntilIdle()
            assertEquals(listOf("set plan 3", "plan", "plan"), hubs.calls)
            assertTrue(model.saved.value)
        }

    @Test
    fun `a change after a save that may have worked goes on over it, and is never lost`() =
        runTest {
            val model = changed()
            hubs.setPlan = { plan ->
                onHub = plan.copy(revision = 4)
                throw failure(HubErrorKind.TIMEOUT)
            }
            hubs.plan = { throw failure(HubErrorKind.OFFLINE) }
            model.save()
            advanceUntilIdle()
            model.edit { it.nudge(0, 1, 0) }

            hubs.plan = { onHub }
            model.save()
            advanceUntilIdle()
            assertFalse(model.saved.value)
            assertNull(model.editing.problem)
            assertEquals(4, model.editing.draft.base.revision)
            assertTrue(model.editing.draft.dirty)

            hubs.calls.clear()
            hubs.setPlan = { plan -> plan.copy(revision = plan.revision + 1).also { onHub = it } }
            model.save()
            advanceUntilIdle()
            assertEquals(listOf("set plan 4"), hubs.calls)
            assertTrue(model.saved.value)
        }

    @Test
    fun `a forbidden save tells the gate and says so`() =
        runTest {
            val model = changed()
            hubs.setPlan = { throw failure(HubErrorKind.FORBIDDEN) }
            model.save()
            advanceUntilIdle()

            assertEquals(SaveProblem.Forbidden, model.editing.problem)
            assertEquals(1, forbidden)
        }

    @Test
    fun `a refused session on saving ends it`() =
        runTest {
            val model = changed()
            hubs.setPlan = { throw failure(HubErrorKind.UNAUTHORIZED) }
            model.save()
            advanceUntilIdle()
            model.save()
            advanceUntilIdle()

            assertEquals(1, refused)
            assertEquals(listOf("set plan 3"), hubs.calls)
        }

    @Test
    fun `a hub that no longer keeps a plan leaves the draft`() =
        runTest {
            val model = changed()
            hubs.setPlan = { throw failure(HubErrorKind.NOT_FOUND) }
            model.save()
            advanceUntilIdle()

            assertEquals(SaveProblem.Unsupported, model.editing.problem)
            assertTrue(model.editing.draft.dirty)
        }

    @Test
    fun `a plan the hub refuses says so`() =
        runTest {
            val model = changed()
            hubs.setPlan = { throw failure(HubErrorKind.MALFORMED) }
            model.save()
            advanceUntilIdle()

            assertEquals(SaveProblem.Refused, model.editing.problem)
        }

    @Test
    fun `any other failure leaves the draft, and saving again sends it again`() =
        runTest {
            val model = changed()
            hubs.setPlan = { throw failure(HubErrorKind.OFFLINE) }
            model.save()
            advanceUntilIdle()

            assertEquals(SaveProblem.Failed(HubErrorKind.OFFLINE), model.editing.problem)
            assertTrue(model.editing.maySave)
            assertEquals(listOf("set plan 3"), hubs.calls)
        }

    @Test
    fun `a new area is chosen, and goes when undone`() =
        runTest {
            val model = model()
            advanceUntilIdle()

            model.addArea("room", "Hall")
            assertEquals(1, model.editing.selection)
            assertEquals(
                "Hall",
                model.editing.draft
                    .area(1)!!
                    .label,
            )

            model.undo()
            assertNull(model.editing.selection)
            assertFalse(model.editing.draft.dirty)
        }
}
