package io.github.dgproman.pihome.hub

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import okio.Buffer
import org.junit.Rule
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class AppCallsTest {
    @get:Rule val hub = FakeHub()

    private val apk = ByteArray(200_000) { (it % 251).toByte() }
    private val sha256 = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val offered = OfferedApp(sha256 = sha256, size = apk.size.toLong(), versionCode = 5000, versionName = "0.5.0")

    private fun serveApk(bytes: ByteArray = apk) =
        hub.answer(
            MockResponse
                .Builder()
                .code(200)
                .setHeader("Content-Type", "application/vnd.android.package-archive")
                .body(Buffer().write(bytes))
                .build(),
        )

    @Test
    fun `the offered app is described without the session`() =
        runTest {
            hub.answer(200, """{"sha256":"$sha256","size":${apk.size},"version_code":5000,"version_name":"0.5.0"}""")

            assertEquals(offered, hub.client().offeredApp())

            val request = hub.takeRequest()
            assertEquals("/app/android.json", request.url.encodedPath)
            assertNull(request.headers["Cookie"])
        }

    @Test
    fun `a hub too old to say the version is read as not saying`() =
        runTest {
            hub.answer(200, """{"sha256":"$sha256","size":${apk.size}}""")

            assertNull(hub.client().offeredApp()?.versionCode)
        }

    @Test
    fun `a hub that offers no app says so with null`() =
        runTest {
            hub.answer(404, """{"detail":"none"}""")

            assertNull(hub.client().offeredApp())
        }

    @Test
    fun `the app is downloaded whole and checked`() =
        runTest {
            serveApk()
            val into = ByteArrayOutputStream()

            hub.client().downloadApp(offered, into)

            assertContentEquals(apk, into.toByteArray())
            val request = hub.takeRequest()
            assertEquals("/app/pihome.apk", request.url.encodedPath)
            assertNull(request.headers["Cookie"])
        }

    @Test
    fun `a file that is not the one described is refused`() =
        runTest {
            serveApk(apk.copyOf().also { it[0] = 42 })

            val failure = assertFailsWith<HubException> { hub.client().downloadApp(offered, ByteArrayOutputStream()) }
            assertEquals(HubErrorKind.UNREADABLE, failure.kind)
        }

    @Test
    fun `a file longer than described is cut off`() =
        runTest {
            serveApk(apk + ByteArray(10))

            val failure = assertFailsWith<HubException> { hub.client().downloadApp(offered, ByteArrayOutputStream()) }
            assertEquals(HubErrorKind.UNREADABLE, failure.kind)
        }

    @Test
    fun `a hub that stopped offering it is not found`() =
        runTest {
            hub.answer(404, """{"detail":"none"}""")

            val failure = assertFailsWith<HubException> { hub.client().downloadApp(offered, ByteArrayOutputStream()) }
            assertEquals(HubErrorKind.NOT_FOUND, failure.kind)
        }
}
