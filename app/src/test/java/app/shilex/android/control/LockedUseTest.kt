package app.shilex.android.control

import app.shilex.android.local.LocalCommand
import app.shilex.android.local.MediaKey
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedUseTest {
    @Test
    fun safeRequestsWorkWhileLocked() {
        listOf(
            LocalCommand.Time, LocalCommand.Date, LocalCommand.Battery, LocalCommand.Torch(true), LocalCommand.SetVolume(40),
            LocalCommand.StepVolume(false), LocalCommand.Mute(true), LocalCommand.Media(MediaKey.Pause), LocalCommand.Timer(60),
            LocalCommand.Alarm(7, 0, null), LocalCommand.Stop,
        ).forEach { assertTrue("$it", LockedUse.allows(it)) }
    }

    @Test
    fun screenAppsAndSettingsNeedUnlocking() {
        listOf(
            LocalCommand.OpenApp("whatsapp"), LocalCommand.ShowNumbers, LocalCommand.TapNumber(3), LocalCommand.Back,
            LocalCommand.Home, LocalCommand.Scroll(true), LocalCommand.PlayVideo("x"), LocalCommand.SkipAd, LocalCommand.HandsFreeOff,
        ).forEach { assertFalse("$it", LockedUse.allows(it)) }
    }

    @Test
    fun onlySafeToolsAndCallsForGemini() {
        listOf("get_current_datetime", "get_weather", "device_control", "media_control", "set_alarm", "set_timer", "call_contact")
            .forEach { assertTrue(it, LockedUse.allowsTool(it)) }
        listOf(
            "whatsapp_send", "sms_send", "email_compose", "reply_send", "reply_prepare", "notifications_check", "watch_messages",
            "calendar_list", "calendar_add", "reminders_list", "recall", "remember", "forget", "ui_read", "ui_click", "ui_tap_seen",
            "ui_type", "open_app", "open_web_search", "play_song", "play_video", "routine_run", "hand_to_user",
        ).forEach { assertFalse(it, LockedUse.allowsTool(it)) }
    }
}
