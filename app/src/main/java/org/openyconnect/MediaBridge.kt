package org.openyconnect

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.telecom.TelecomManager
import android.view.KeyEvent
import org.openyconnect.protocol.Music
import org.openyconnect.protocol.Notify

/**
 * Phone media ↔ dash music page (see [Music]). Reading the active player needs notification access
 * (same listener as calls/Maps); answering and ending calls needs ANSWER_PHONE_CALLS.
 */
object MediaBridge {
    private val last = IntArray(3) { Music.IDLE }

    /** Fills [Music] from the active player and the audio route; called with every phone status (2 s). */
    fun refresh(ctx: Context) {
        val c = runCatching {
            ctx.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(ctx, NotifListener::class.java))
        }.getOrNull()?.let { l -> l.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: l.firstOrNull() }
        val md = c?.metadata
        Music.title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        Music.artist = (md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty()
        Music.album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        Music.playing = c?.playbackState?.state == PlaybackState.STATE_PLAYING
        Music.headset = ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type in HEADSETS
        }
    }

    private val HEADSETS = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET)

    /** Dash buttons arrive in every 6B (~6/s) while held, so act on the change from idle, once per press. */
    fun onControls(ctx: Context, music: Int, volume: Int, tel: Int, log: (String) -> Unit) {
        val now = intArrayOf(music, volume, tel)
        for (i in 0..2) {
            if (now[i] == last[i]) continue
            last[i] = now[i]
            if (now[i] == Music.IDLE) continue
            when (i) {
                0 -> key(ctx, when (now[i]) { 1 -> KeyEvent.KEYCODE_MEDIA_NEXT; 2 -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; 3, 4 -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; else -> null })
                1 -> when (now[i]) {
                    5 -> volume(ctx, AudioManager.ADJUST_RAISE)
                    6 -> volume(ctx, AudioManager.ADJUST_LOWER)
                }
                2 -> call(ctx, answer = now[i] == 1, log)
            }
            log("Dash button: ${listOf("music", "volume", "call")[i]} ${now[i]}")
        }
    }

    private fun key(ctx: Context, code: Int?) {
        code ?: return
        val am = ctx.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun volume(ctx: Context, dir: Int) =
        ctx.getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)

    @Suppress("DEPRECATION", "MissingPermission")
    private fun call(ctx: Context, answer: Boolean, log: (String) -> Unit) {
        val ringing = Notify.ringing
        val name = Notify.callerName; val number = Notify.callerNumber
        // WhatsApp & co. aren't Telecom calls: press the buttons on their call notification instead.
        val voip = NotifListener.voipActive
        if (voip) {
            if (!NotifListener.voipCall(answer)) log("Call button: no answer/decline button on the call notification")
        } else {
            if (ctx.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED)
                return log("Dash call button ignored: allow \"Phone calls\" permission to answer/end from the bike")
            val tm = ctx.getSystemService(TelecomManager::class.java)
            runCatching { if (answer) tm.acceptRingingCall() else tm.endCall() }.onFailure { return log("Call button failed: ${it.message}") }
        }
        if (!answer && ringing) AutoReply.onRejected(ctx, name, number, voip, log)
    }
}
