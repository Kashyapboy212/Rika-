# Installing JARVIS

JARVIS isn't on the Play Store, so it's installed from the APK file.

1. **Download** `JARVIS-<version>-Android.apk` from the [Releases](../../releases) page,
   on your phone.
2. *(Optional, recommended)* **Check the file.** The release notes list its SHA-256; it must
   match. Every release is signed with the same key, whose SHA-256 fingerprint is
   `01:4C:15:BC:4A:2C:E2:05:FC:F0:35:35:BB:08:70:8D:78:BA:89:E4:C6:1B:FD:16:E5:83:F2:A0:7A:F2:5C:3B`.
   Android refuses to update JARVIS with a file signed by any other key.
3. **Open the APK.** Android asks to allow installing from your browser or Files app
   ("Install unknown apps"): allow it for that app, then tap **Install**.
4. **Open JARVIS** and follow the setup: allow the microphone. The free Gemini API key from
   [Google AI Studio](https://aistudio.google.com/apikey) is optional: hands-free voice control
   and phone commands (open apps, numbers, back, volume, torch, time) work without it; questions
   and messages need it.

## Hands-free voice control (for someone who can't touch the phone)

A helper does these steps once, by touch:

1. **Phone control:** JARVIS → Settings → Permissions → Phone control → Open → JARVIS → On.
   On Android 13+, Android first blocks this for installed-from-file apps: open
   **Settings → Apps → JARVIS → ⋮ (top right) → Allow restricted settings**, then turn on JARVIS
   under **Settings → Accessibility → Installed apps**.
2. **Hands-free mode:** JARVIS → Settings → Voice control → Hands-free mode → on.
3. **Keep it running:** Settings → Permissions → Background running → set JARVIS to
   **Unrestricted** (Samsung: Battery → Unrestricted), so the phone doesn't stop "Hey Jarvis".
4. *(Optional)* **How long JARVIS waits** for the next command: Settings → Voice control
   (15, 20, 30, 60 seconds or Never; default 20).
5. **Practise:** Settings → Voice control → Practise. Say "Hey Jarvis", then "show numbers",
   "tap 2", "tap Blue", "scroll down", "cancel", "go back".

Then, by voice only: "Hey Jarvis" → "open YouTube" → "show numbers" → "tap 5" → "scroll down" →
"go back" → "hide numbers". Hindi and Hinglish work too ("numbers dikhao", "paanch dabao",
"wapas jao"). Say "help" to hear the commands.

- **"Stop listening"**: closes listening; "Hey Jarvis" opens it again.
- **"Turn off Jarvis" / "Jarvis band karo"**: also ends screen control (the screen times out
  normally again).
- **"Microphone off" / "mic poora band karo"**: all listening stops, even for "Hey Jarvis".
  To turn it back on, someone taps **Turn listening on** on JARVIS's Home screen.

While a session is active the screen stays on (a small "JARVIS active" chip shows it); pressing
the power button ends it.

## Optional features

- **Notification briefing** ("summarize my notifications", "WhatsApp ka summary batao"):
  Settings → Notification briefing → on, allow notification access, tick the apps it may read.
- **Lock screen:** Settings → Lock screen. Safe requests and voice-confirmed calls work while the
  phone is locked; for calls, tap Allow under "Calls from the lock screen".
- **Learn my routines:** Settings → Personalization (off until you turn it on).
- **Floating orb:** Settings → Floating orb → allow "Display over other apps".

## Updating

Download the newer APK and open it: it installs over the old one and keeps your settings.

## Uninstalling

Settings → Apps → JARVIS → Uninstall. This deletes everything JARVIS stored.
