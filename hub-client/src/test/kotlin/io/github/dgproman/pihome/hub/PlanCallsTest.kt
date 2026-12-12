package io.github.dgproman.pihome.hub

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PlanCallsTest {
    @get:Rule val hub = FakeHub()

    private val kitchen = PlanArea("kitchen", "Kitchen", x = 0, y = 0, width = 6, height = 4)
    private val porch = PlanPlace(PlanPlace.RELAY, "porch-light", x = 0.40625, y = 0.25)
    private val plan = HousePlan(revision = 3, columns = 16, rows = 12, areas = listOf(kitchen), places = listOf(porch))

    private val planJson =
        """
        {"revision":3,"columns":16,"rows":12,
         "areas":[{"kind":"kitchen","label":"Kitchen","x":0,"y":0,"width":6,"height":4}],
         "places":[{"kind":"relay","id":"porch-light","x":0.40625,"y":0.25}]}
        """

    @Test
    fun `the plan is read`() =
        runTest {
            hub.answer(200, planJson)

            assertEquals(plan, hub.client().plan())
            val request = hub.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/v1/plan", request.target)
        }

    @Test
    fun `fields this client does not know are skipped, and kinds it does not know are kept`() =
        runTest {
            hub.answer(
                200,
                """
                {"revision":1,"columns":8,"rows":20,"colour":"blue",
                 "areas":[{"kind":"sauna","label":"Sauna","x":1,"y":2,"width":3,"height":4,"floor":2}],
                 "places":[{"kind":"camera","id":"gate","x":0,"y":1,"angle":90}]}
                """,
            )

            assertEquals(
                HousePlan(
                    revision = 1,
                    columns = 8,
                    rows = 20,
                    areas = listOf(PlanArea("sauna", "Sauna", 1, 2, 3, 4)),
                    places = listOf(PlanPlace("camera", "gate", 0.0, 1.0)),
                ),
                hub.client().plan(),
            )
        }

    @Test
    fun `a plan nobody has drawn is read as empty`() =
        runTest {
            hub.answer(200, """{"revision":0,"columns":16,"rows":12,"areas":[],"places":[]}""")

            assertEquals(HousePlan(0, 16, 12, emptyList(), emptyList()), hub.client().plan())
        }

    @Test
    fun `the plan is written whole, with the revision it was made over, and read back from the answer`() =
        runTest {
            hub.answer(200, planJson.replace("\"revision\":3", "\"revision\":4"))

            assertEquals(plan.copy(revision = 4), hub.client().setPlan(plan))
            val request = hub.takeRequest()
            assertEquals("PUT", request.method)
            assertEquals("/v1/plan", request.target)
            assertEquals("1", request.headers["X-Pihome-CSRF"])
            assertEquals(Json.parseToJsonElement(planJson), Json.parseToJsonElement(request.text))
        }

    @Test
    fun `an empty plan is written with every field, empty lists included`() =
        runTest {
            hub.answer(200, """{"revision":1,"columns":16,"rows":12,"areas":[],"places":[]}""")

            hub.client().setPlan(HousePlan(0, 16, 12, emptyList(), emptyList()))

            assertEquals(
                Json.parseToJsonElement("""{"revision":0,"columns":16,"rows":12,"areas":[],"places":[]}"""),
                Json.parseToJsonElement(hub.takeRequest().text),
            )
        }

    @Test
    fun `a viewer is refused once`() =
        runTest {
            hub.answer(403, """{"detail":"Forbidden"}""")

            assertEquals(HubErrorKind.FORBIDDEN, assertFailsWith<HubException> { hub.client().setPlan(plan) }.kind)
            assertEquals(1, hub.requestCount)
        }

    @Test
    fun `each refusal is told apart`() =
        runTest {
            val answers =
                listOf(
                    404 to HubErrorKind.NOT_FOUND,
                    409 to HubErrorKind.CONFLICT,
                    422 to HubErrorKind.MALFORMED,
                    503 to HubErrorKind.SERVER,
                )
            for ((status, kind) in answers) {
                hub.answer(status, """{"detail":"no"}""")
                assertEquals(kind, assertFailsWith<HubException> { hub.client().setPlan(plan) }.kind, "$status")
            }
        }

    @Test
    fun `a plan of the wrong shape is unreadable`() =
        runTest {
            hub.answer(200, """{"revision":true,"columns":16,"rows":12,"areas":[],"places":[]}""")

            assertEquals(HubErrorKind.UNREADABLE, assertFailsWith<HubException> { hub.client().plan() }.kind)
        }

    @Test
    fun `a place that is not a number is a fault in this client, and nothing is sent`() =
        runTest {
            val broken = plan.copy(places = listOf(porch.copy(x = Double.NaN)))

            assertEquals(HubErrorKind.UNEXPECTED, assertFailsWith<HubException> { hub.client().setPlan(broken) }.kind)
            assertEquals(0, hub.requestCount)
        }

    @Test
    fun `a hub that does not implement the plan says it has none`() =
        runTest {
            val bare =
                object : Hub by hub.client() {
                    override suspend fun plan(): HousePlan = super<Hub>.plan()

                    override suspend fun setPlan(plan: HousePlan): HousePlan = super<Hub>.setPlan(plan)
                }

            assertEquals(HubErrorKind.NOT_FOUND, assertFailsWith<HubException> { bare.plan() }.kind)
            assertEquals(HubErrorKind.NOT_FOUND, assertFailsWith<HubException> { bare.setPlan(plan) }.kind)
        }
}
