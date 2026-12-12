package io.github.dgproman.pihome.hub

import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The house in src/contractTest/hub, read and switched as the app does. */
class HouseContractTest {
    private val hub = ContractHub.current

    @Test
    fun `relays switch one at a time and all together`() =
        runTest {
            val client = hub.signIn()

            assertEquals(listOf("porch-light", "gate-light"), client.relays().map { it.id })

            val porch = client.setRelay("porch-light", on = true)
            assertEquals(Relay("porch-light", "Porch light", on = true, automatic = true), porch)
            assertTrue(client.relays().first { it.id == "porch-light" }.on)

            val all = client.setAllRelays(on = false)
            assertEquals(listOf("porch-light", "gate-light"), all.map { it.id })
            assertTrue(all.none { it.on })
            assertTrue(client.relays().none { it.on })

            val failure = assertFailsWith<HubException> { client.setRelay("cellar-light", on = true) }
            assertEquals(HubErrorKind.NOT_FOUND, failure.kind)

            client.logOut()
        }

    @Test
    fun `a reading shows on its sensor, and the rule it matches switches its relay for a while`() =
        runTest {
            // Motion changing to true is what fires the rule, so it starts from false.
            hub.pushReading("porch-motion", """{"motion":false}""")
            hub.pushReading("porch-motion", """{"motion":true,"temperature":21.5,"humidity":40.0}""")
            val client = hub.signIn()

            val sensor = client.sensors().single()
            assertEquals("porch-motion", sensor.id)
            assertEquals("Porch motion sensor", sensor.label)
            assertFalse(sensor.stale)
            assertEquals(300.0, sensor.staleAfterSeconds)
            assertNotNull(sensor.lastSeen)
            val motion = assertIs<Reading.Value<Boolean>>(sensor.motion)
            assertTrue(motion.value)
            assertNotNull(motion.at)
            val temperature = assertIs<Reading.Value<Double>>(sensor.temperature)
            assertEquals(21.5, temperature.value)
            assertNotNull(temperature.at)
            assertEquals(40.0, assertIs<Reading.Value<Double>>(sensor.humidity).value)

            val gate = client.relays().first { it.id == "gate-light" }
            assertTrue(gate.on)
            assertTrue(assertNotNull(gate.holdExpiresAt) > Instant.now())

            assertEquals(
                listOf(
                    AutomationRule(
                        id = "porch-motion-light",
                        enabled = true,
                        onlyAfterDark = false,
                        trigger = AutomationRule.Trigger(device = "porch-motion", motion = true),
                        action = AutomationRule.Action(relay = "gate-light", state = SwitchState.ON, holdSeconds = 600.0),
                    ),
                ),
                client.rules(),
            )

            client.logOut()
        }

    @Test
    fun `a relay with its automation off is switched off and left alone by its rule`() =
        runTest {
            val client = hub.signIn()
            client.setRelay("gate-light", on = true)

            val off = client.setAutomatic("gate-light", automatic = false)
            assertEquals(Relay("gate-light", "Gate light", on = false, automatic = false), off)

            // The change to true that fires the rule, which now leaves the relay alone.
            hub.pushReading("porch-motion", """{"motion":false}""")
            hub.pushReading("porch-motion", """{"motion":true}""")
            val gate = client.relays().first { it.id == "gate-light" }
            assertFalse(gate.on)
            assertEquals(false, gate.automatic)

            // By hand it still switches, and that does not hand it back to the rules.
            assertEquals(false, client.setRelay("gate-light", on = true).automatic)

            // Handed back, it is switched by nothing until the rule fires again.
            val on = client.setAutomatic("gate-light", automatic = true)
            assertEquals(Relay("gate-light", "Gate light", on = true, automatic = true), on)

            client.setRelay("gate-light", on = false)
            client.logOut()
        }

    @Test
    fun `the plan is saved whole, and a write over a stale revision is refused`() =
        runTest {
            val client = hub.signIn()
            val before = client.plan()

            val drawn =
                before.copy(
                    areas = listOf(PlanArea("yard", "Yard", x = 0, y = 0, width = 4, height = 3)),
                    places =
                        listOf(
                            PlanPlace(PlanPlace.RELAY, "porch-light", x = 0.25, y = 0.5),
                            PlanPlace(PlanPlace.SENSOR, "porch-motion", x = 0.75, y = 0.5),
                        ),
                )
            val saved = client.setPlan(drawn)
            assertTrue(saved.revision > before.revision)
            assertEquals(drawn.copy(revision = saved.revision), saved)
            assertEquals(saved, client.plan())

            val failure = assertFailsWith<HubException> { client.setPlan(drawn) }
            assertEquals(HubErrorKind.CONFLICT, failure.kind)
            assertEquals(saved, client.plan())

            client.logOut()
        }

    @Test
    fun `a device that has not announced itself is listed with nothing known about it`() =
        runTest {
            val client = hub.signIn()

            val device = client.devices().single()
            assertEquals("workshop-pc", device.id)
            assertEquals("Workshop PC", device.label)
            assertEquals("pc-power", device.kind)
            assertNull(device.address)
            assertNull(device.announcedAt)
            assertNull(device.state)

            client.logOut()
        }
}
