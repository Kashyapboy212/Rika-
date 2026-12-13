# Hands-free test (with a person who can't touch the phone)

## One-time setup by a caregiver (about 5 minutes)

1. Install the 0.2.0 APK over the old one (settings and the API key are kept).
2. Open JARVIS → Settings → **Hands-free mode**: on. Allow the microphone when asked.
3. Settings → Permissions → **Phone control** → Turn on → JARVIS → On (Android's Accessibility).
4. Settings → Permissions → **Background running** → set JARVIS to *Unrestricted* (Samsung:
   Battery → Unrestricted), so the phone doesn't stop the listener.
5. Recommended for Hindi and other languages: phone Settings → Google → *Voice* / *Speech* →
   **Offline speech recognition** → download **Hindi** (and any other language he speaks). Without
   the Hindi pack this phone hears Hindi through the Indian-English recogniser: "पीछे जाओ" worked
   ("Piche jao"), but single short words like "तीन" did not. "Number teen" / "number three" worked.
6. Optional, for unlocking by voice: install **Voice Access** (Google) and turn it on. JARVIS
   lights the screen and opens the phone's own unlock; it never unlocks it or handles a PIN.
7. Put the phone where he can be heard, ideally within an arm's length.

After a reboot or an app update, listening comes back by itself when Android reconnects phone
control (tested: no need to open the app).

## The test (repeat 5 times)

| Step | He says | Expected |
|------|---------|----------|
| 1 | "Hey Jarvis" … beep … "Open YouTube and play a video" | YouTube opens and plays the first video |
| 2 | (wait until the video is playing aloud) "Hey Jarvis" | Video pauses, short beep, yellow "Listening…" pill at the top |
| 3 | "पीछे जाओ" (or "go back") | Phone goes back |
| 4 | "Hey Jarvis" again | It listens again, no touching or reopening |
| 5 | "Hey Jarvis" … "show numbers" … "number three" | Yellow numbers appear; control 3 is tapped |
| 6 | "Hey Jarvis" … "hands-free off" | Listening stops; the notification goes away |

Write down for each try: did the beep come (yes/no), did it do the right thing, and anything it
said back. If something fails, Settings → About shows the version; the diagnostic log has only
timings, never words.

## What was tested on the developer's phone (28 Nov 2026)

Samsung Galaxy M31 (SM-M315F), Android 12 (API 31), release-signed GitHub build 0.2.0 installed
over 0.1.0. The "voice" was a Mac speaker (macOS voices Rishi/Aman/Tara/Lekha) next to the phone,
which is harder than a person close by.

- Wake word, quiet room: 8 of 8 heard after the fixes (confidence mostly 1.00).
- "Open YouTube and play a video": understood on the phone; YouTube opened and the first video
  played, repeatedly (from a fresh YouTube start and from a paused watch page).
- "Hey Jarvis" while that video played: heard in about half the tries at medium volume (2 of 4
  at volume 6/15, with the laptop voice); when heard, the video paused every time and the beep
  played. At volume 9-10/15 the laptop voice was not heard over the video.
- The command after the beep while a video had been playing: **not recognised in 3 of 3 laptop
  tries**; with no video playing, "please go back" / "पीछे जाओ" went back 2 of 2 and 3 of 3.
  This needs the real voice test above.
- "Show numbers" on YouTube: 15 numbered controls; "number three" tapped control 3, and the numbers
  refreshed for the new screen.
- On the Settings app (protected), numbers were refused, as designed.
- A video that itself says "Hey Jarvis …" woke JARVIS (a wake phrase can't tell who is speaking).
  Its following words reached the command step once before the fix; now JARVIS waits for the video
  to be silent and, if it isn't, accepts only on-phone commands and sends nothing to Gemini.
- Screen off → wake lights the screen first (fixed after the test found YouTube opening behind a
  dark screen). **A locked phone with a PIN was not tested** (the test phone has no lock).
- Restarting the app or an update: listening resumed by itself.

## YouTube ad investigation (28 Nov 2026, paused unfinished)

Galaxy M31, GitHub release build, laptop speaker as the voice. Fixed in code, with tests where pure:

| # | Problem (how it showed) | Cause found | Fix | Checked on phone |
|---|---|---|---|---|
| 1 | No "skip ad" command; during an ad JARVIS said "didn't catch that" | No such command; with media playing only phone commands are allowed | `SkipAd` command (EN/HI/Hinglish + recogniser sound-alikes "skip at", "skip 8"); presses YouTube's visible Skip, waits up to ~9 s for it, says when an ad can't be skipped | Routing yes; a real Skip press **not yet observed** |
| 2 | "Skip" during an ad pressed Next; screen reads saw "no YouTube" | Screen reads used Android's "active window", which can be empty or another window | Read the top app window (`ControlService.appRoot`) for find, numbers, scroll, snapshot | Partly (still saw one "other app" read; see open items) |
| 3 | After "Cancel", video stayed paused | YouTube doesn't resume after two quick focus losses (listening, then the spoken "Okay") | Cancel resumes after the reply; if the video isn't playing 1.5 s after a turn, JARVIS presses Play once (not after "pause" or "home") | Yes, 3 of 3 |
| 4 | "Hey Jarvis" over a video rejected | Needed the name in 6 consecutive guesses; name-alone needed 0.9 | 3 guesses; name-alone 0.7 (confidence check unchanged) | Wake over video: about 2 of 4 at media volume 3-4, 0 of 4 at 6+ |
| 5 | Picking a video titled "Install…" by number asked for the Allow card | Title's first word "Install" looked like a risky button | Video tiles (views / "play video" / duration) are content; money words still refuse | Unit-tested; not repeated on phone |
| 6 | After an ad was opened, every "play…" showed the advertiser page | Its page sits on YouTube's task | Open YouTube with a fresh task; speak if YouTube doesn't appear | Yes |
| 7 | "Play X" could open a Short or a sponsored result | First-tile rule only skipped "Shorts" text | Also skip "Sponsored"/"Visit advertiser" tiles | Not yet |
| 8 | No sound when listening timed out | — | Short low "stopped listening" tone | Not yet |

Open items when this resumes: a real Skip press; "no video found" twice on fresh search; one read
still saw "other app" during an ad; wake over loud media (volume 6+) is the main limit, needs a
product decision (e.g. cap video volume in hands-free); full matrix (Hindi, headphones, network
loss, lock, long session) not run.

## JARVIS never taps ads (28 Nov 2026)

To protect the developer's AdSense/AdMob account (an automated tap on an ad is an invalid
click), every tap route (numbers, grid, Gemini's ui tools) refuses ads in `ActionGate`:
labels such as "Sponsored", "Ad ·", "Visit advertiser", "प्रायोजित", and plain controls
inside an ad card (`ControlService.nearAd`). The user's own "skip ad" is the only exception.
JARVIS's own banner and full-screen ads are in its own package, which is never tapped.

Found while testing on the M31 (YouTube search "AI app", sponsored ChatGPT/Canva cards):
- JARVIS's view lacked the ad card layer, so "Sponsored" wasn't seen: the service now asks for
  the full tree (`flagIncludeNotImportantViews`).
- YouTube labels a whole ad card "Sponsored – <ad text>" (long): long labels count when they
  start with an ad marking.
- An auto-playing preview's changing caption made every number "stale": numbers now stay with
  their controls; only a changed or moved control is stale, and a number given out after the
  user began speaking is never tapped.
Phone result: ad title, ad Install button and ad image refused (3 of 3); a normal result still
opened; numbers stayed stable while the preview played. Builds keep Google's test ad IDs.

## Wake word over videos: diagnosis (28 Nov 2026, resumed)

Galaxy M31, laptop voice (Rishi), Sourav Joshi vlog playing. Phone clock was 1.45 s ahead of
the Mac's; times below are corrected.

| Measured | Result |
|---|---|
| Wake under video, media volume 4 | 2 of 4 |
| Wake under video, media volume 7 | 2 of 4, then 2 of 3 |
| Command after a wake, under video (vol 7) | 2 of 2 worked (the earlier "3 of 3 not recognised" was the test window closing too soon) |
| Wake delay after "Hey Jarvis" ends | 0.9 s in a quiet room, about 2 s under video |
| Words lost when the command follows at once | about the first 0.7 s (spoken before listening starts, under video) |
| False wakes from the video itself | 2 in about 10 minutes (conf 0.62, 0.74) |
| Wake engine speed under video | 12 ms per 80 ms chunk (slowest 94): keeps up; not the cause |

Offline bench (scratchpad `bench/`): the app's Vosk wake logic on 16 synthetic "Hey Jarvis"
clips (8 voices x 2 speeds) mixed into vlog-like talk. Same picture as the phone, harsher:
the 3-word grammar catches about 2 of 3 calls when the voice is 10 dB above the talk but
false-wakes on ordinary words; adding decoy words or a second check stops false wakes but
then misses most real calls. Conclusion: the small Vosk model can't separate "Jarvis" from
talking well enough; tuning its rules only trades misses for false wakes. A stronger wake
detector (a neural model trained for "Hey Jarvis", with weights we own) is the real fix.

## Several requests in one sentence (28 Nov 2026)

`local/Steps.kt` splits a sentence at "and", "then", "aur", "phir", "uske baad", commas. If every
part is a phone command, `StepRunner` runs them in order on the phone, waiting for each to take
effect (after "play …" it waits until something is playing, up to 12 s) and stopping at the first
failure; one reply sums up. If only some parts are phone commands, the whole sentence goes to
Gemini (before, the phone grabbed it as one command: "play X vlog and set volume to 50" became a
YouTube search for "x vlog set volume 50"). A number tap may only be the first step. The log
shows the plan's shape (command names, "?N" for an N-word part that isn't one), never words.

Phone results (M31, laptop voice, each run on its own):

| Said | Result |
|---|---|
| Play Sourav Joshi vlog and set volume to 40 percent | On the phone 2 of 4 (vlog played, volume 40%); the other 2 went to Gemini because the start was misheard ("log seriously…"), which still did both |
| Torch on and tell me the battery / Torch on, then what time is it | On the phone, both steps, in order |
| Torch off and tell me the battery | On the phone, both steps |
| Scroll down and then go back (YouTube) | On the phone, both steps |
| Torch on karo phir volume kam karo | On the phone: torch on, volume 7 → 5 |
| Torch off and tell me a joke | Gemini: torch off, then a joke |

Found while testing: while a Gemini conversation is open (until 3 quiet minutes pass), "Hey
Jarvis, …" goes into that conversation, not to the phone's planner; once Gemini only told the
time for "torch off, then what time is it". Not fixed yet.

### Inside an open Gemini conversation (28 Nov 2026)

Cause found: Gemini's own transcript (JARVIS's screen) showed the start of quiet, distant speech
was lost: "Torch on please" arrived as "dot", "Torch off, then what time is it" as "Then what time
is it?". Gemini didn't drop a request; it never heard it.

- Gemini's start-of-speech sensitivity set to HIGH (`LiveProtocol`): "torch on please" understood
  2 of 3 (was 0 of 3), "torch off, then what time is it" fully done 1 of 3 (was 0). Better, not
  solved. A 20 ms commit threshold was tried but not measured (test cut short) and not kept.
- Safety net (`SkippedSteps`, `ToolRunner.afterTurn`): after Gemini's turn, a simple phone setting
  (flashlight, volume, mute, play/pause) the user asked for alongside other requests, which Gemini
  didn't touch, is done by the phone and Gemini is told. Unit-tested; it can only act on words
  Gemini's transcript contains, so it didn't fire in the clipped-start tests above.
- Bug found and fixed (`Habits.stopExpecting`): a phrase handed to Gemini was "learned" as the
  meaning of any phone command Gemini ran in the next 60 s, even for a later request in the same
  conversation. In tests "what is the capital of France" and "tell me a short joke" became torch
  commands. Now only the first request's own turn teaches its words. Phrases learned wrongly
  before the fix stay until Settings → Forget learned.
- Also seen once: the socket closed with 1008 "session is already connected to an existing
  client" three times and the session ended (connection lost). Not investigated yet.

## Lock screen and typed commands (30 Nov 2026)

Phone results (M31, locked; it later reported a secure lock, so tests most likely ran on a truly
locked phone): "what time is it" answered, "torch on" / "torch off" worked, "open WhatsApp"
refused ("That needs the phone unlocked"), the phone stayed locked. Not tested on the phone:
Gemini requests while locked (the phone had no internet: Wi-Fi off, no SIM), the call
confirmation (a voice test of calling was blocked by the test harness's safety check; no call
was placed), and the Home type box (the phone now has a secure lock; it wasn't bypassed).
Seen: with no internet the Gemini session gave up after 3 retries; whether the user is told by
voice was not checked.

## No internet, said aloud (30 Nov 2026)

- Before handing a request to Gemini, the phone checks for internet (`data/Network`). Offline,
  JARVIS says at once: "There's no internet, so I can only do phone things now: the time, torch,
  volume, music, alarms and timers." (before: about 6 s of retries, then silence).
- A Gemini conversation that ends with a problem (connection lost, microphone busy) now says it
  aloud, adding "There's no internet" when offline (`VoiceService.watchState`); the 3-quiet-minutes
  stop stays silent.
- Phone (M31, locked, no Wi-Fi or SIM): "Who wrote the Ramayana?" → offline reply, Gemini not
  tried, back to the wake word; "What time is it" still answered. The mid-conversation case was
  not tested (it needs the internet to drop during a chat; Wi-Fi was left as it was).

## Voice control, active session, mic states, listening window (30 Nov 2026, in progress)

Built (196 unit tests pass, lint clean, debug APK builds): tap by label (asks for a number when
two controls match), help, stop listening, "Turn off Jarvis / Jarvis band karo / OK Jarvis bandh
ho jao" (ends screen control), "Microphone off / mic poora band karo" (all recording off until
"Turn listening on" is tapped on Home), dictation guard, short-command rule for keyword commands,
no silent grid fallback, practice screen (Settings → Voice control → Practise), truthful wake
badge ("Listening for Hey Jarvis" / Mic busy / Mic off / JARVIS active), mic busy tone and
"listening again", mic-permission-missing notice and automatic resume, active session with a
touch-through "JARVIS active" chip holding the display on (FLAG_KEEP_SCREEN_ON; no timeout
setting change, no wake lock), ended by voice, power button or service stop, 30-minute idle
safety stop; listening window 15/20/30/60 s/Never (default 20) that pauses while the user
speaks and JARVIS answers; follow-ups that aren't phone commands are ignored (never sent to
Gemini) unless addressed "Jarvis, …"; no-internet → "Shall I turn on Wi-Fi?" → Quick Settings tile.

Verified on the M31 (laptop voice): the English acceptance sequence (open YouTube → show numbers →
tap 2 → scroll down → go back → hide numbers → stop listening), all on the phone; "JARVIS active"
chip shown over Android Settings and the screen stayed on 55+ s with a 15 s timeout (WindowManager
SCREEN_BRIGHT wake lock held for JARVIS); Hindi "YouTube kholo", "number dikhao", "sunna band karo".
Found and fixed on the phone: "tap two" heard as "tattoo", "hide" heard as "height", an unmatched
word ended the numbers loop, room speech reaching Gemini in follow-ups, end phrase missed inside a
Gemini chat. Not yet verified on the phone (the phone locked itself during the timeout test):
display sleeping after "Jarvis band karo", power-button lock, Never mode over 2 minutes, the 19-s
command, video playing, misheard Hindi number retry, Send/approval card by number, mic
revoke/restore, "Microphone off" releasing every recorder, the Wi-Fi offer.

## Learn my routines and notification briefing (30 Nov 2026, built, not yet tried on the phone)

Routines (`learn/Routines`, `local/Personal`, `local/RoutineTalk`): opt-in; counts the user's own
successful commands per "Hey Jarvis" session (retries once); offers "show numbers after opening X
through me" after 3 sessions where it is the usual follow-up; yes / no (asks again after a week) /
don't ask again; runs only after JARVIS opened that app, never on a manual open; phrases taught
("when I say …, …") or offered after a rephrase, only for navigation and simple settings, never
taps, sending, calling, paying or the microphone. Voice: what have you learned about me, why did you
show numbers, forget my YouTube routine, stop learning, turn off my routines, forget everything.
Unit-tested: three-session threshold, usual-follow-up rule, ask-once, exact scope, forgotten stays
forgotten after restart, protected aliases refused.

Notification briefing (`notify/Briefing`, `Briefed`, `Briefer`, `BriefingTalk`): opt-in, empty app
list; per-message one-way ids; group summaries, ongoing/silent notices skipped; hidden previews and
codes/bank alerts handled; counts only when locked; up to three items, priority apps first; follow-ups
"read the second one", "tell me more about WhatsApp", "repeat" use the list as spoken; an item is
marked heard only after it was spoken to the end; unplugging headphones stops it. Unit-tested with
the brief's synthetic set (two chat messages + group summary, "Meeting cancelled", hidden preview,
OTP), mid-briefing arrival, new-since across app-only and all-app briefings, restart, repost with one
new message, refreshed timestamps, stopped-halfway resume. Not tested on the phone yet: real
notifications, access revocation, locked playback, headphone unplug. Known limit: "bas, stop" can't
interrupt mid-item (JARVIS doesn't listen while it speaks); items not yet spoken are kept for next time.
