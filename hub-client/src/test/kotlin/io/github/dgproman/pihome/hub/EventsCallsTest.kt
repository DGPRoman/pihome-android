package io.github.dgproman.pihome.hub

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Rule
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class EventsCallsTest {
    @get:Rule val hub = FakeHub()

    private fun stream(body: String) =
        hub.answer(
            MockResponse
                .Builder()
                .code(200)
                .setHeader("Content-Type", "text/event-stream")
                .body(body)
                .build(),
        )

    @Test
    fun `the stream is read into relays and sensors, with the last motion`() =
        runTest {
            stream(
                """
                retry: 3000

                event: relays
                data: {"relays":[{"id":"porch-light","label":"Porch light","on":true,"hold_expires_at":null,"automatic":true}]}

                : keep-alive

                event: sensors
                data: {"sensors":[{"id":"yard","label":"Yard","stale":false,"motion":false,"last_motion_at":null}]}

                event: sensor
                data: {"id":"yard","label":"Yard","stale":false,"motion":true,"motion_updated_at":"2026-12-09T14:02:11Z","last_motion_at":"2026-12-09T14:02:11Z"}

                event: something-newer
                data: {}

                """.trimIndent() + "\n",
            )

            val events = hub.client().events().toList()

            assertEquals(3, events.size)
            assertEquals(
                HouseEvent.Relays(listOf(Relay("porch-light", "Porch light", on = true, automatic = true))),
                events[0],
            )
            val sensors = assertIs<HouseEvent.Sensors>(events[1]).sensors
            assertEquals(null, sensors.single().lastMotionAt)
            val changed = assertIs<HouseEvent.SensorChanged>(events[2]).sensor
            val at = Instant.parse("2026-12-09T14:02:11Z")
            assertEquals(Reading.Value(true, at), changed.motion)
            assertEquals(at, changed.lastMotionAt)

            val request = hub.takeRequest()
            assertEquals("/v1/events", request.target)
            assertEquals("text/event-stream", request.headers["Accept"])
            assertEquals("pihome_session=${TOKEN.value}", request.headers["Cookie"])
        }

    @Test
    fun `a hub without a stream says not found`() =
        runTest {
            hub.answer(404, """{"detail":"Not Found"}""")
            val e = assertFailsWith<HubException> { hub.client().events().toList() }
            assertEquals(HubErrorKind.NOT_FOUND, e.kind)
        }

    @Test
    fun `a refused session is a refusal`() =
        runTest {
            hub.answer(401, """{"detail":"Not authenticated"}""")
            val e = assertFailsWith<HubException> { hub.client().events().toList() }
            assertEquals(HubErrorKind.UNAUTHORIZED, e.kind)
        }

    @Test
    fun `a page that is not an event stream is not the hub`() =
        runTest {
            hub.answer(
                MockResponse
                    .Builder()
                    .code(200)
                    .setHeader("Content-Type", "text/html")
                    .body("<html>captive portal</html>")
                    .build(),
            )
            val e = assertFailsWith<HubException> { hub.client().events().toList() }
            assertEquals(HubErrorKind.NOT_THE_HUB, e.kind)
        }

    @Test
    fun `an event that breaks the schema is unreadable`() =
        runTest {
            stream("event: relays\ndata: {\"relays\":\"nope\"}\n\n")
            val e = assertFailsWith<HubException> { hub.client().events().toList() }
            assertEquals(HubErrorKind.UNREADABLE, e.kind)
        }

    @Test
    fun `data on several lines is joined, and a field without a space is read`() =
        runTest {
            val events =
                flowOf("event:relays", "data: {\"relays\":", "data:[]}", "", "data: orphan").serverSentEvents().toList()
            assertEquals(listOf(ServerSentEvent("relays", "{\"relays\":\n[]}")), events)
        }
}
