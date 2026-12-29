package org.openyconnect.protocol

/** What the app should assume about a vehicle until the rider changes it. */
data class Model(
    val name: String,
    /** False for scooters: a CVT has no gears or shift point. */
    val gears: Boolean = true,
    val tankL: Float = 11f, val lowFuelL: Float = 1.5f,
    /** Where the tachometer turns red, and where its scale ends. */
    val redRpm: Int = 9500, val maxRpm: Int = 12000,
    val service: List<Maintenance.Item> = Maintenance.defaults,
    /** Whether [Usage.speeds] is known to hold for this ECU. */
    val speedBands: Boolean = false,
    /** Coolant °C at which starts were seen to count in each FF65 range (from 0). */
    val startTemps: Map<Int, Int> = emptyMap(),
    /** What the ECU reports as throttle opening with the grip fully turned. */
    val fullThrottle: Double = 100.0,
    /** Whether the dash can show text: names, messages, music, navigation, weather. */
    val dashText: Boolean = true,
) {
    /** Throttle for display: 100 % = grip fully turned. */
    fun throttle(pct: Double): Double = (pct * 100 / fullThrottle).coerceAtMost(100.0)
}

/** Vehicles by the model code the ECU reports (local F197). Unknown ones get the R15M's setup. */
object Models {
    private val R15M = Model("Yamaha R15M")

    /**
     * Tank, reserve and service items from Yamaha's GDR155 owner's manual (BBP-F8199-EZ). Its chart says 1,000 km for oil
     * in one market while the scooter's own OIL light comes on every 3,000 km; this follows the light.
     * The red zone is our choice, a little above peak power (8,000 rpm): the manual gives none.
     */
    private val AEROX_155 = Model("Yamaha Aerox 155", gears = false, tankL = 5.5f, lowFuelL = 1.1f, redRpm = 8500, maxRpm = 10000,
        speedBands = true, startTemps = mapOf(5 to 20, 6 to 30, 7 to 45, 8 to 85), // starts at 19, 30, 43 + 49 and 87 °C
        fullThrottle = 85.0, dashText = false, // reads 85.0-85.4 with the grip fully turned
        service = listOf(
            Maintenance.Item(101, "Engine oil", 3000, 180),
            Maintenance.Item(102, "Final transmission oil", 6000, 0),
            Maintenance.Item(103, "Air filter", 6000, 0),
            Maintenance.Item(104, "Spark plug", 6000, 0),
            Maintenance.Item(105, "V-belt check", 4000, 0),
            Maintenance.Item(106, "V-belt replacement", 25_000, 0),
            Maintenance.Item(107, "Coolant", 12_000, 0),
            Maintenance.Item(108, "Brake fluid", 0, 730),
        ))

    fun of(code: String?): Model = when (code) {
        "BPD1" -> R15M
        "BLV8" -> AEROX_155
        else -> R15M.copy(name = "Yamaha")
    }
}
