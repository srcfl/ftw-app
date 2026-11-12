package energy.ftw.wire.protocol

import energy.ftw.shared.parseJson
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The wire half of CarWireTests in CarsTests.swift: the car's names come
 * from the registry, and a car and a charger's car read as the box writes
 * them. The car's level, words and goal days (`Car.level`, `CarText`,
 * `CarsModel`), the watch's car sources and CarsFlowTests come with the
 * model port.
 */
class CarsTests {
    @Test
    fun theCarNamesAreTheRegistrys() {
        assertEquals(Contract.CAR_FIELDS, CarField.entries.map { it.raw })
        assertEquals(Contract.CHARGER_CAR_FIELDS, ChargerCarField.entries.map { it.raw })
        assertEquals(Contract.CAR_SOC_SOURCES, CarSocSource.entries.map { it.raw })
        assertEquals(Contract.CAR_IDENTIFIED_BY, CarIdentifiedBy.entries.map { it.raw })
        assertTrue(Contract.SCOPES.contains(Contract.SCOPE_CARS_WRITE))
        // The box spells each one in snake_case on its HTTP routes.
        assertEquals("soc_permille", CarField.SOC_PERMILLE.http)
        assertEquals("ready_by_min", CarField.GOAL_READY_BY_MIN.http)
        assertEquals("readyByMin", CarField.GOAL_READY_BY_MIN.wire)
        assertEquals("car_identified_by", ChargerCarField.CAR_IDENTIFIED_BY.http)
    }

    /**
     * Fredrik's box on 17 October 2026, its VIN left out: the Tesla, an
     * hour old from Home Assistant, with nothing delivered since. The wire
     * half of `theHomeBoxsCarReadsAsTheCarsOwnLevelAnHourOld`.
     */
    @Test
    fun theHomeBoxsCarReads() {
        val wire = assertNotNull(parseJson(HOME_BOX))
        val car = assertNotNull(wire["cars"]?.array?.firstOrNull()?.let { Car.fromJson(it) })
        assertEquals("264348898b35373ce3d9c9473fae9704", car.id)
        assertTrue(car.boxMinted)
        assertEquals("Car 1", car.name)
        assertEquals(76_000.0, car.capacityWh)
        assertEquals(listOf("tesla-ha"), car.sources)
        // The level as the box sent it, before any model reads it.
        assertEquals(720, car.socPermille)
        assertEquals("vehicle", car.socSource)
        assertEquals(4067.0, car.socAgeS)
        assertEquals(800, car.chargeLimitPermille)
        assertEquals(0.0, car.energySinceWh)
        assertEquals(Car.Goal(targetPermille = 800, readyByMin = 420, days = 127, finishAtLimit = false), car.goal)
    }

    /** The wire half of `aChargerNamesItsCarAndTheResultCarriesIt`: the charger's car, and the car in a result. */
    @Test
    fun aChargerNamesItsCarAndTheResultCarriesIt() {
        val json = """
            {"id":"easee","driver_name":"easee","plugged_in":true,"max_charge_w":11000,"session":"s9","car_identified_by":"asking",
            "choose":["6f1d2a3b4c5d6e7f8091a2b3c4d5e6f7","0a1b2c3d4e5f60718293a4b5c6d7e8f9"],"soc_source":"unknown"}
        """.trimIndent()
        val c = assertNotNull(ChargerCar.fromJson(assertNotNull(parseJson(json))))
        assertTrue(c.asking && c.carId.isEmpty() && c.session == "s9")
        assertEquals(2, c.choose.size)

        val result = CmdResult.from(
            Cbor.map(
                "cmdId" to Cbor.Text("c"), "state" to Cbor.Text("applied"),
                "car" to Cbor.map(
                    "id" to Cbor.Text(ZOE), "socPermille" to Cbor.int(450), "socSource" to Cbor.Text("manual"), "socAgeS" to Cbor.int(5),
                    "energySinceWh" to Cbor.int(0), "socEstimate" to Cbor.Bool(false), "surplusOnly" to Cbor.Bool(false),
                ),
                "charger" to Cbor.map("session" to Cbor.Text("s9"), "carId" to Cbor.Text(ZOE), "carIdentifiedBy" to Cbor.Text("tap")),
            ),
        )
        assertEquals(450, result.car?.socPermille)
        assertEquals(ChargerCar(session = "s9", carId = ZOE, identifiedBy = "tap"), result.charger)
    }

    /** The wire half of `aMintedIDIsOneTheBoxTakes`; `CarsModel.goalDays` comes with the model. */
    @Test
    fun aMintedIDIsOneTheBoxTakes() {
        val id = Car.mintId()
        assertTrue(Car.isId(id))
        assertNotEquals(Car.mintId(), id)
        assertFalse(Car.isId("ABCDEF0123456789abcdef0123456789"))
    }

    private companion object {
        val HOME_BOX = """
            {"cars":[{"id":"264348898b35373ce3d9c9473fae9704","box_minted":true,"name":"Car 1","make":"Tesla","capacity_wh":76000,
            "soc_permille":720,"soc_source":"vehicle","soc_age_s":4067,"energy_since_wh":0,"soc_estimate":false,"charge_limit_permille":800,
            "goal":{"target_permille":800,"ready_by_min":420,"days":127,"finish_at_limit":false},"surplus_only":false,"sources":["tesla-ha"]}],"removed":null}
        """.trimIndent()

        /** FTWDemo's `DemoCars.zoe`. */
        const val ZOE = "0a1b2c3d4e5f60718293a4b5c6d7e8f9"
    }
}
