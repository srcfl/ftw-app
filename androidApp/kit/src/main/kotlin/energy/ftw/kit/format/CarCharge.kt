package energy.ftw.kit.format

import energy.ftw.wire.protocol.Car

/**
 * The most a car's own charger takes, and on how many phases. The plan
 * holds to it when the house charger gives more. 0 and 0 is a car nobody
 * has set, planned at the charger's power.
 */
public data class CarCharge(val maxW: Int, val phases: Int) {
    public constructor(car: Car) : this(Math.round(car.maxW).toInt(), car.phases)

    /** "11 kW, three phases", with the figure a car is sold with. */
    val label: String
        get() {
            val power = when {
                maxW <= 0 -> null
                else -> SOLD[maxW]?.let { AppWords.decimal(it) + " kW" } ?: AppWords.power(maxW.toDouble())
            }
            val on = when (phases) {
                1 -> CarWords.text("one phase")
                2 -> CarWords.text("two phases")
                3 -> CarWords.text("three phases")
                else -> null
            }
            return listOfNotNull(power, on).joinToString(", ").ifEmpty { CarWords.text("Not set") }
        }

    public companion object {
        public val unset: CarCharge = CarCharge(0, 0)

        /**
         * What cars are sold with. The watts are whole amps at 230 V, so
         * 11 kW is the 16 A step and not the one below it. Some cars, VW's
         * among them, take 7.4 kW on two phases.
         */
        public val known: List<CarCharge> = listOf(
            CarCharge(3_680, 1), CarCharge(7_360, 1), CarCharge(7_360, 2), CarCharge(11_040, 3), CarCharge(22_080, 3),
        )

        private val SOLD = mapOf(3_680 to "3.7", 7_360 to "7.4", 11_040 to "11", 22_080 to "22")

        /**
         * The choices for a car. One the box got elsewhere, such as from an
         * assistant, keeps a row of its own.
         */
        public fun choices(current: CarCharge = unset): List<CarCharge> {
            val all = listOf(unset) + known
            return if (current in all) all else all + current
        }
    }
}
