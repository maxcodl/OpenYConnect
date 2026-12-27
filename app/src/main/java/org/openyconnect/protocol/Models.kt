package org.openyconnect.protocol

/** Vehicle facts by the model code the ECU reports (local F197). */
object Models {
    private const val AEROX_155 = "BLV8"

    fun name(code: String?): String? = when (code) {
        null -> null
        "BPD1" -> "Yamaha R15M"
        AEROX_155 -> "Yamaha Aerox 155"
        else -> "Yamaha"
    }

    /** False for scooters: a CVT has no gears to show. */
    fun hasGears(code: String?) = code != AEROX_155
}
