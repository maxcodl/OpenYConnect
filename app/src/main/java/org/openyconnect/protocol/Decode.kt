package org.openyconnect.protocol

/**
 * Human-readable fields for the locals we understand. Labels and scale factors come from the
 * stock app's LocalId0x* labels and the MessageId0x6A_Groups0x09 / 0x6B_Groups0x05 getters.
 * Unknown locals return nothing; "(raw)" marks values whose unit the stock code doesn't state.
 */
object Decode {
    const val GEAR = "Gear (from RPM/speed)"

    // 1DC中の運転時間・走行距離分布: one count per driving cycle, binned by its time × distance.
    // FF62 = 30 u16 slots; stock labels slots 0,1,5,6,10,11 as regions 11,12,21,22,31,32 → 6 rows × 5 columns.
    private val FF62_REGIONS = IntArray(30) { (it / 5 + 1) * 10 + it % 5 + 1 }

    // R15M (BPD1) ECU always sends gear 0. RPM per km/h in each gear, measured on a ride for 1-4;
    // 5-6 extrapolated from the R15 V4 gearbox ratios (0.957, 0.840).
    private val RPM_PER_KMH = doubleArrayOf(265.0, 175.0, 127.0, 104.0, 87.0, 76.0)

    /** Clutch in / coasting / slow speed gives a meaningless ratio, so only answer while driving. */
    fun gear(rpm: Int, kmh: Int, throttle: Int): String {
        if (kmh < 8 || throttle == 0) return "–"
        val r = Math.log(rpm.toDouble() / kmh)
        val i = RPM_PER_KMH.indices.minBy { Math.abs(Math.log(RPM_PER_KMH[it]) - r) }
        return "${i + 1}"
    }

    fun fields(f: Frame): List<Pair<String, String>> {
        val out = f.locals.flatMap(::local)
        // Last trip economy: F702 (0.1 km) over F701 (0.01 mL), both in the 6A sent at connect.
        val km = f.locals.find { it.id == 0xF702 }?.let { u32(it.data) / 10.0 }
        val ml = f.locals.find { it.id == 0xF701 }?.let { u32(it.data) / 100.0 }
        return if (km != null && ml != null && ml > 0) out + ("Last trip economy" to "%.1f km/L".format(km / (ml / 1000))) else out
    }

    private fun u32(d: ByteArray) = d.take(4).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) }

    fun local(l: Local): List<Pair<String, String>> {
        val d = l.data
        fun u(o: Int, n: Int) = if (o + n > d.size) 0L else (0 until n).fold(0L) { a, i -> (a shl 8) or (d[o + i].toLong() and 0xFF) }
        fun b(o: Int) = u(o, 1).toInt()
        fun ascii() = String(d, Charsets.US_ASCII).trim()
        fun regions(ids: IntArray) = ids.withIndex().joinToString(" ") { (i, r) -> "$r:${u(i * 2, 2)}" }
        return when (l.id) {
            0xF190 -> listOf("VIN" to ascii())
            0xF194 -> listOf("ECU software no." to d.hex())
            0xF197 -> listOf("Model code" to ascii())
            // F1A1 grew by 540 over a 539 s connection → seconds.
            0xF1A1 -> listOf("ECU powered time" to "%.1f h".format(u(0, 4) / 3600.0))
            0xF1A2 -> listOf("Ignition-on count" to "${u(0, 2)}")
            0xF421 -> listOf("Distance since warning lamp (raw)" to "${u(0, 2)}")
            0xF44D -> listOf("Engine time since warning lamp (raw)" to "${u(0, 2)}")
            // Previous trip. F701 = ∫023E dt exactly (5774 vs 5774.2 on the 2026-10-01 ride); 0.01 mL fits injector time.
            // F702 = 21 after a 2.1 km trip (odometer), so 0.1 km, not the stock app's /100.
            0xF701 -> listOf("Last trip fuel" to "%.1f mL".format(u(0, 4) / 100.0))
            0xF702 -> listOf("Last trip distance" to "%.1f km".format(u(0, 4) / 10.0))
            0x0048 -> listOf("Odometer" to "%.1f km".format(u(0, 4) / 10.0))
            // Byte offset = stock DATAnn - 1. Engine off: RPM 0, battery 0 V, load 100 %.
            // Gear/mode/switch bytes stayed constant on a ride (BPD1), so this ECU probably doesn't fill them.
            0x0001 -> if (d.size < 33) emptyList() else listOf(
                "RPM" to "${u(0, 2)}",
                "Speed" to "${b(2)} km/h",
                GEAR to gear(u(0, 2).toInt(), b(2), b(8)),
                "Coolant/engine temp" to "${b(14) - 30} °C",
                "Intake air temp" to "${b(15) - 30} °C",
                "Battery voltage" to "%.2f V".format(b(6) * 18.75 / 256),
                "Throttle opening" to "%.1f %%".format(b(8) * 125.0 / 256),
                "TPS voltage" to "%.2f V".format(b(7) * 5.0 / 256),
                "Engine load" to "%.1f %%".format(b(27) * 100.0 / 255),
                "Injection time" to "%.1f ms".format(b(3) * 0.5),
                "ISC opening" to "%.1f".format(b(5) * 0.5),
                "Ignition timing" to "${b(4) - 30} °",
                "Intake pressure" to "%.1f kPa".format(b(16) * 127.0 / 256),
                "Atmospheric pressure" to "%.1f kPa".format(b(18) * 127.0 / 256),
                "O2 sensor voltage" to "%.2f V".format(b(11) * 5.0 / 256),
                // Formulas as in the stock app (offsets of 50/100 look odd but are what it uses).
                "O2 feedback correction" to "%.1f %%".format((b(22) - 50) * 100.0 / 256),
                "Fuel trim short" to "%.1f %%".format((b(29) - 100) * 100.0 / 256),
                "Fuel trim long" to "%.1f %%".format((b(30) - 100) * 100.0 / 256),
                "Fuel system status" to "${b(26)}",
                "Riding mode" to "${b(20) - 128}",
                "FI fault count" to "${b(23)}",
                "FI fault DTC" to "%04X".format(u(24, 2)),
            )
            // Fuel flow, 0.01 mL/s (integrates to F701). Correlates 0.93 with injection time × rpm.
            0x023E -> listOf("Fuel flow" to "%.2f L/h".format(u(0, 2) * 0.036))
            0xFF62 -> listOf("Driving-cycle time/distance histogram" to regions(FF62_REGIONS))
            0xFF63 -> listOf("FF63 counters 1–4 (raw)" to (0 until 4).joinToString(" ") { "${u(it * 2, 2)}" })
            // Start of 2026-10-01 ride at 30 °C bumped range 7.
            0xFF65 -> listOf("Engine temp at start, ranges 1–12" to (0 until 12).joinToString(" ") { "${u(32 + it * 2, 2)}" })
            0xFF67 -> listOf("Distance (FF67, raw)" to "${u(48, 4)}")
            // Stock app labels FF64, FF66, FF68–FF7F as "FFD" (70 raw bytes) and uploads them unparsed.
            0xFF64, 0xFF66, in 0xFF68..0xFF7F -> listOf("ECU record %04X".format(l.id) to "opaque (uploaded raw by stock app)")
            else -> emptyList()
        }
    }
}
