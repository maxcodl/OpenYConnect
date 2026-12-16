package org.openyconnect.protocol

import org.junit.Assert.*
import org.junit.Test

/** Byte strings captured from a real bike, with its unit ID, passkey and VIN serial replaced by dummies (checksums fixed). */
class FrameTest {
    private val auth = "AA 01 7F 00 35 30 30 30 30 30 30 30 30 30 30 41 42 43 44 30 30 30 30 30 30 64 30 38 31 33 31 33 63 64 32 35 39 34 30 66 65 62 64 31 34 32 62 64 63 64 64 38 33 63 61 38 31 00 00 31"
    private val authOk = "5A 01 7F 01 01 01 00 23"
    private val live6B = "6B 05 00 01 21 00 00 00 00 28 00 01 22 00 00 00 10 00 1D 69 56 00 00 CB 80 80 00 85 00 00 00 00 FF 00 80 82 80 80 00 48 04 00 00 F3 BF 01 1D 01 FF 01 17 01 FF 01 19 01 FF 21 77"
    private val vin6A = "6A 09 F1 90 11 4D 45 31 52 47 36 37 48 31 53 30 30 30 30 30 30 30 F1 94 04 12 75 E0 40 F1 97 04 42 50 44 31 F1 A1 04 00 11 90 10 F1 A2 02 0A 41 F4 21 02 00 0C F4 4D 02 00 2B F7 01 04 00 00 00 00 F7 02 04 00 00 00 00 00 A2"

    @Test fun authFrames() {
        val c = Credentials("0000000000ABCD", "123456")
        val uuid = "d081313cd25940febd142bdcdd83ca81"
        // First bonding: real ccuId + passkey, flag 1. Checksum includes the start byte.
        val first = Pairing.authFrame(c, uuid, true, 0)
        assertEquals(auth.substring(0, 3 * 19) + "31 32 33 34 35 36 " + auth.substring(3 * 25, 3 * 57) + "01 00 " + "%02X".format(Codec.checksum(first, 59)), first.hex())
        assertEquals(Codec.checksum(first, 59), first[59])
        // Reconnect: zeros, flag 0.
        val re = Pairing.authFrame(c, uuid, false, 0)
        assertEquals("0".repeat(20), String(re, 5, 20, Charsets.US_ASCII))
        assertEquals(0, re[57].toInt())
    }

    @Test fun parsesAuthReply() {
        val f = FrameParser().feed(authOk.unhex()).single()
        assertEquals(0x5A, f.type)
        assertEquals(1, f.local(Pairing.LOCAL_AUTH_RESULT)!!.data[0].toInt())
    }

    @Test fun reassemblesSplitAndConcatenatedFrames() {
        val stream = (authOk + " " + vin6A + " " + live6B).unhex()
        val p = FrameParser()
        val out = stream.toList().chunked(20).flatMap { p.feed(it.toByteArray()) }
        assertEquals(listOf(0x5A, 0x6A, 0x6B), out.map { it.type })
        assertEquals("ME1RG67H1S0000000", String(out[1].local(0xF190)!!.data))
        assertEquals(listOf(0x0001, 0x0048, 0x011D, 0x0117, 0x0119), out[2].locals.map { it.id })
    }

    @Test fun resyncsAfterGarbageAndBadChecksum() {
        val bad = live6B.unhex().also { it[it.size - 1] = 0 }
        val out = FrameParser().feed(byteArrayOf(0x01, 0x02) + bad + authOk.unhex())
        assertEquals(listOf(0x5A), out.map { it.type })
    }

    /** Stock BleMediaData.pattern0 (0x62 group 7), minus its placeholder checksum byte. */
    private val media0 = "62 07 05 8A 08 00 00 00 00 00 00 00 00 05 8B 08 00 00 00 55 55 55 55 00 05 9A 1E" + " 00".repeat(30) +
        " 05 9B 1E" + " 00".repeat(30) + " 05 9C 1E" + " 00".repeat(30) + " 05 9D 08 00 F8 30 55 FF FF FF FF 05 9E 08 FF FF FF FF FF FF FF FF 00"

    @Test fun phoneStatusMatchesStockTemplate() {
        val f = PhoneStatus.frame(java.time.LocalDateTime.of(2026, 9, 30, 14, 5, 9), 87, 3, 0)
        val expect = media0.unhex().also {
            byteArrayOf(0x07, 0xEA.toByte(), 9, 30, 14, 5, 9, (87 shl 1).toByte()).copyInto(it, 5) // clock + battery
            it[23] = 0x30 // signal 3 bars in the high nibble
        }
        assertEquals((expect + Codec.checksum(expect)).hex(), f.hex())
    }

    @Test fun decodesCapturedFrames() {
        val p = FrameParser()
        val f = p.feed((vin6A + " " + live6B).unhex()).flatMap(Decode::fields).toMap()
        assertEquals("ME1RG67H1S0000000", f["VIN"])
        assertEquals("BPD1", f["Model code"])
        assertEquals("0", f["RPM"])
        assertEquals("–", f["Gear (from RPM/speed)"])
        assertEquals("75 °C", f["Coolant/engine temp"])
        assertEquals("100.7 kPa", f["Atmospheric pressure"])
        assertEquals("6239.9 km", f["Odometer"])
    }

    @Test fun decodesTripFuel() {
        // 6A after the 2026-10-01 ride: 2.1 km, 57.74 mL.
        val f = Decode.fields(Frame(0x6A, listOf(Local(0xF701, "00 00 16 8E".unhex()), Local(0xF702, "00 00 00 15".unhex())), 0)).toMap()
        assertEquals("57.7 mL", f["Last trip fuel"])
        assertEquals("2.1 km", f["Last trip distance"])
        assertEquals("36.4 km/L", f["Last trip economy"])
        assertEquals("1.08 L/h", Decode.local(Local(0x023E, "00 1E".unhex())).toMap()["Fuel flow"])
    }

    @Test fun recordsTrip() {
        // 60 s at 36 km/h, 3000 rpm, 0.30 mL/s, sampled every 500 ms; odometer silent → distance from speed.
        val r = TripRecorder(0)
        val t = Telemetry(rpm = 3000, kmh = 36, fuelMlPerS = 0.30, coolant = 80, fresh = true)
        for (ms in 500L..60_000L step 500) r.sample(t, ms)
        val trip = r.snapshot(60_000, withTrace = true)
        assertEquals(0.6, trip.distanceKm, 1e-9)
        assertEquals(18.0, trip.fuelMl, 1e-9)
        assertEquals(33.3, trip.kmPerL!!, 0.05)
        assertEquals(13, trip.trace.size) // every 5 s
        // A 10-minute gap (link drop) adds at most MAX_GAP_S.
        r.sample(t, 660_000)
        assertEquals(62.0, r.snapshot().engineS, 1e-9)
    }

    @Test fun naviFrameMatchesStockPacking() {
        // Turn right (Google 7 → icon 1) in 250 m, roundabout exit 0; destination 4.2 km / 10 min; then left (6 → 4) in 1.2 km.
        val f = FrameParser().feed(Navi.frame(Navi.Step(Navi.TURN_RIGHT, 250, "Turn right", destMeters = 4200, destSeconds = 600,
            next = Navi.TURN_LEFT to 1200), 0)).single()
        assertEquals(0x60, f.type)
        assertEquals("10 01 09 C4 04 00 0C 10", f.local(0x0592)!!.data.hex()) // state 1, 2500 = 250 m ×10 (unit m), 12 = 1.2 km (unit km)
        assertEquals("00 A4 00 2A 00 00 00 00", f.local(0x0593)!!.data.hex()) // 10 min, unit km, 42 = 4.2 km
        assertEquals(61, f.local(0x0595)!!.data.size)
        assertEquals("Turn right", String(f.local(0x0595)!!.data.copyOfRange(1, 21), Charsets.UTF_16BE))
        assertEquals("00 00 00 00 00 00 00 00", Navi.idle(0).let { FrameParser().feed(it).single().local(0x0592)!!.data.hex() })
    }

    @Test fun parsesMapsGuidance() {
        val s = MapsParser.parse(listOf("250 m", "Turn right onto MG Road", "12 min · 4.2 km · ETA 10:42"))!!
        assertEquals(Navi.TURN_RIGHT, s.maneuver); assertEquals(250, s.meters); assertEquals(4200, s.destMeters); assertEquals(720, s.destSeconds)
        val r = MapsParser.parse(listOf("1.1 km", "At the roundabout, take the 2nd exit"))!!
        assertEquals(Navi.ROUNDABOUT_CLOCKWISE, r.maneuver); assertEquals(2, r.roundaboutExit); assertEquals(1100, r.meters)
        assertEquals(Navi.SLIGHT_LEFT, MapsParser.maneuver("Slight left toward NH 66"))
        assertNull(MapsParser.parse(listOf("Navigating")))
    }

    @Test fun odometerCalibration() {
        val one = listOf(1000.0 to 1012.0)
        assertEquals(1062.0, OdoCal.shown(1050.0, one), 1e-9)                 // offset only
        val two = one + (1100.0 to 1113.0)                                     // dash counted 101 km over 100 ECU km
        assertEquals(1.01, OdoCal.rate(two)!!, 1e-9)
        assertEquals(1113.0 + 50 * 1.01, OdoCal.shown(1150.0, two), 1e-9)
        assertNull(OdoCal.rate(one + (1005.0 to 1017.0)))                      // too close to trust a rate
        assertEquals(two, OdoCal.parse(OdoCal.encode(two)))
    }

    @Test fun qrRoundTrip() {
        val plain = "0000000000ABCD1234560000"
        val order = intArrayOf(7, 14, 20, 0, 12, 17, 6, 22, 2, 13, 10, 1, 16, 19, 8, 21, 23, 5, 15, 3, 9, 18, 4, 11)
        val qr = CharArray(24).also { for (i in 0 until 24) it[order[i]] = plain[i] }.concatToString()
        assertEquals(Credentials("0000000000ABCD", "123456"), Pairing.parseQr(qr))
        assertNull(Pairing.parseQr(plain.lowercase()))
    }

    @Test fun gearFromRpmAndSpeed() {
        assertEquals("1", Decode.gear(2650, 10, 20))
        assertEquals("3", Decode.gear(3810, 30, 20))
        assertEquals("–", Decode.gear(3810, 30, 0))
    }

    @Test fun notificationSlotsAndTexts() {
        Notify.reset(); Notify.connected = true
        Notify.message("com.whatsapp", "WhatsApp", "Alice", "Hi")
        assertEquals("05 00", Notify.slotBytes().hex()) // slot 3 + slot 4 (SNS) = 1
        Notify.caller("Bob"); Notify.callState(1)
        assertEquals("45 00", Notify.slotBytes().hex())
        Notify.callState(0) // ringing ended: slot 1 = 2; the missed icon (slot 2) waits for the dialer's notification
        assertEquals("85 00", Notify.slotBytes().hex())
        val f = FrameParser().feed(Notify.telFrame(0)).single()
        assertEquals(0x61, f.type)
        val title = f.local(0x058E)!!.data
        assertEquals(1, title[0].toInt()) // sequence number
        assertEquals("WhatsApp", String(title, 1, 30, Charsets.UTF_16BE).trimEnd(' '))
        Notify.telFrame(1)
        val cleared = FrameParser().feed(Notify.telFrame(2)).single().local(0x058F)!!.data
        assertEquals(2, cleared[0].toInt()) // texts sent twice, then cleared with a new sequence number
        assertTrue(cleared.drop(1).all { it == 0.toByte() })
    }

    @Test fun oilDueByKmOrTime() {
        // Changed at 7000 km on day 100, every 3000 km / 182 days.
        val oil = Maintenance.Item(1, "Engine oil", 3000, 182, 7000.0, 100)
        val ok = Maintenance.status(oil, 8000.0, 130)!!
        assertEquals(2000.0, ok.kmLeft!!, 0.01); assertEquals(0, ok.level)
        assertEquals(1, Maintenance.status(oil, 9800.0, 130)!!.level)   // 93 % of distance
        assertEquals(2, Maintenance.status(oil, 7100.0, 300)!!.level)   // 200 days > 182
        assertEquals(0.0, Maintenance.status(oil, null, 100)!!.used, 0.0)
    }

    @Test fun tripTrackRoundTrip() {
        val r = TripRecorder(0)
        r.fix(10.01234, 76.34567, 5000)
        val t = r.snapshot(6000, withTrace = true).copy(rating = 4)
        val back = org.openyconnect.TripStore.fromJson(org.openyconnect.TripStore.toJson(listOf(t))).single()
        assertArrayEquals(intArrayOf(5, 1001234, 7634567), back.track.single())
        assertEquals(4, back.rating)
    }
}
