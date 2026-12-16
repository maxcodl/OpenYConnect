package org.openyconnect.protocol

/**
 * Dash music page. Phone → bike (stock RealDataRepository / MessageId0x62_Groups0x07):
 *   0x62 locals 059A artist, 059B album, 059C title: UTF-16BE, 15 chars in 30 bytes;
 *   058B byte2 bit7 = headset connected; 0x60/0594 byte0 bits 1-0 = 1 playing, 0 stopped.
 * Bike → phone: 6B locals 0117 music (1 next, 2 previous, 3/4 play-pause), 011D volume (5 up, 6 down),
 * 0119 call (1 answer, 0 decline / hang up); 0xFF = no press (stock SwitchControlRepository).
 * With empty fields the dash shows "Song data unavailable".
 */
object Music {
    @Volatile var title = ""
    @Volatile var artist = ""
    @Volatile var album = ""
    @Volatile var playing = false
    @Volatile var headset = false

    fun text(s: String): ByteArray = s.take(15).toByteArray(Charsets.UTF_16BE).copyOf(30)

    const val LOCAL_MUSIC = 0x0117
    const val LOCAL_VOLUME = 0x011D
    const val LOCAL_TEL = 0x0119
    const val IDLE = 0xFF
}
