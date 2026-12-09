package io.github.dgproman.pihome.update

import io.github.dgproman.pihome.FakeHubs
import io.github.dgproman.pihome.MainDispatcherRule
import io.github.dgproman.pihome.failure
import io.github.dgproman.pihome.hub.HubErrorKind
import io.github.dgproman.pihome.hub.OfferedApp
import io.github.dgproman.pihome.session.HOME
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class UpdateViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val hubs = FakeHubs()
    private val newer = OfferedApp(sha256 = "ab".repeat(32), size = 3, versionCode = 5000, versionName = "0.5.0")

    /** What the installer was handed, and what it does with it. */
    private val installed = ByteArrayOutputStream()
    private var installing: suspend () -> Unit = {}
    private val installer =
        AppInstaller { _, write ->
            write(installed)
            installing()
        }

    private fun model(
        version: Long = 4000,
        offers: Boolean = true,
    ) = UpdateViewModel(hubs.at(HOME.address, null), installedVersion = version, offers = offers, installer = installer)

    @Test
    fun `a newer app on the hub is offered`() =
        runTest {
            hubs.offeredApp = { newer }
            val model = model()

            model.check()

            assertEquals(UpdateState.Available(newer), model.state.value)
        }

    @Test
    fun `the same version or an older one is not`() =
        runTest {
            for (version in listOf(5000L, 6000L)) {
                hubs.offeredApp = { newer }
                val model = model(version)
                model.check()
                assertEquals(UpdateState.None, model.state.value)
            }
        }

    @Test
    fun `an app of no known version is not offered`() =
        runTest {
            hubs.offeredApp = { newer.copy(versionCode = null) }
            val model = model()

            model.check()

            assertEquals(UpdateState.None, model.state.value)
        }

    @Test
    fun `a build that cannot be updated does not even ask`() =
        runTest {
            hubs.offeredApp = { newer }
            val model = model(offers = false)

            model.check()

            assertEquals(UpdateState.None, model.state.value)
            assertEquals(emptyList<String>(), hubs.calls)
        }

    @Test
    fun `a hub that cannot be asked offers nothing, and says nothing`() =
        runTest {
            hubs.offeredApp = { throw failure(HubErrorKind.OFFLINE) }
            val model = model()

            model.check()

            assertEquals(UpdateState.None, model.state.value)
        }

    @Test
    fun `updating downloads into the installer and leaves the offer for a person who declines`() =
        runTest {
            hubs.offeredApp = { newer }
            hubs.downloadApp = { _, into -> into.write(byteArrayOf(1, 2, 3)) }
            val handed = CompletableDeferred<Unit>()
            installing = { handed.await() }
            val model = model()
            model.check()

            model.install()
            runCurrent()
            assertEquals(UpdateState.Downloading(newer), model.state.value)

            handed.complete(Unit)
            advanceUntilIdle()
            assertArrayEquals(byteArrayOf(1, 2, 3), installed.toByteArray())
            assertEquals(UpdateState.Available(newer), model.state.value)
        }

    @Test
    fun `a download that fails says so, and can be tried again`() =
        runTest {
            hubs.offeredApp = { newer }
            hubs.downloadApp = { _, _ -> throw failure(HubErrorKind.UNREADABLE) }
            val model = model()
            model.check()

            model.install()
            advanceUntilIdle()

            assertEquals(UpdateState.Available(newer, failed = true), model.state.value)
        }

    @Test
    fun `android refusing the file says so too`() =
        runTest {
            hubs.offeredApp = { newer }
            hubs.downloadApp = { _, _ -> }
            installing = { throw IOException("no room") }
            val model = model()
            model.check()

            model.install()
            advanceUntilIdle()

            assertEquals(UpdateState.Available(newer, failed = true), model.state.value)
        }

    @Test
    fun `a failure is kept through the next check of the same version`() =
        runTest {
            hubs.offeredApp = { newer }
            hubs.downloadApp = { _, _ -> throw failure(HubErrorKind.OFFLINE) }
            val model = model()
            model.check()
            model.install()
            advanceUntilIdle()

            model.check()

            assertEquals(UpdateState.Available(newer, failed = true), model.state.value)
        }
}
