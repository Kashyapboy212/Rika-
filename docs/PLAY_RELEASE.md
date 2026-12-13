# Google Play release notes for JARVIS 0.2.0

Prepared 28 November 2026 from the official pages below (read that day). Policies change; check
each link again before submitting. Nothing here is approval by Google.

## Sources checked (28 Nov 2026)

- Use of the AccessibilityService API: https://support.google.com/googleplay/android-developer/answer/10964491
- Policy announcement, 29 Oct 2026 (isAccessibilityTool / disclosure clarification, ≥30 days to comply): https://support.google.com/googleplay/android-developer/answer/18100766
- Permissions and APIs that access sensitive information: https://support.google.com/googleplay/android-developer/answer/16558241
- Target API level: https://support.google.com/googleplay/android-developer/answer/11926878 and https://developer.android.com/google/play/requirements/target-sdk
- Foreground service types (microphone, while-in-use): https://developer.android.com/develop/background-work/services/fgs/service-types and https://developer.android.com/about/versions/14/changes/fgs-types-required
- Testing requirement for new personal accounts: https://support.google.com/googleplay/android-developer/answer/14151465
- Play Billing deprecation schedule: https://developer.android.com/google/play/billing/deprecation-faq ; prepaid plans: https://developer.android.com/google/play/billing/subscriptions and https://developer.android.com/google/play/billing/lifecycle/subscriptions
- AdMob placement policy: https://support.google.com/admob/answer/6275345 and https://support.google.com/admob/answer/6128877
- Firebase Analytics data collection / consent mode: https://firebase.google.com/docs/analytics/android/configure-data-collection and https://developers.google.com/tag-platform/security/guides/app-consent?platform=android

## Decisions made for the Play build (flavor `play`)

| Topic | Rule found | What the Play build does |
|---|---|---|
| AI and Accessibility | The API may not be used to let an app autonomously initiate, plan and execute actions; fixed, rule-based automation is allowed. | **Gemini cannot read or operate the screen** (no `ui_*`, ticket-booking or screen-reading tools; `open_app` doesn't return the screen; the instructions say so). Accessibility is used only for direct voice commands with fixed rules: back, home, scroll, "show numbers" + a number, grid squares, and pressing Play after the user asks for a song or video. The GitHub APK keeps the opt-in Gemini screen control. |
| `isAccessibilityTool` | Only for apps whose core purpose is supporting people with disabilities; others need prominent disclosure and consent. | **Not set.** JARVIS's primary purpose is a general voice assistant; the hands-free mode alone doesn't make it an accessibility tool. A prominent disclosure (what is read, that it stays on the phone, what taps happen) is shown before the Accessibility settings open. Re-assess only if the app is repositioned as a disability tool; that is Google's call. |
| Target SDK | New apps and updates: Android 16 (API 36) from 31 Aug 2026. | `compileSdk`/`targetSdk` 36, AGP 8.13.2, Gradle 8.14.3, Kotlin 2.2.21. |
| 16 KB pages | Native libraries must be 16 KB aligned for apps targeting Android 15+. | ONNX Runtime updated to 1.29.0; lint reports no 16 KB warnings. |
| Microphone FGS | A microphone foreground service can't be started from the background; needs a visible notification. | Started while JARVIS is on screen or from the bound Accessibility service after reboot (worked on the test phone, Android 12; **verify on Android 14+**). Notification with "Turn off"; "Hey Jarvis, hands-free off" by voice. Declare the microphone FGS in Play Console with a video. |
| Play Billing | Library 8+ required for new apps/updates from 31 Aug 2026. Prepaid plans don't auto-renew; users top up. | Billing 8.3.0; one subscription product with a **prepaid 12-month base plan** (₹99). Pending purchases enabled for prepaid plans. |
| Ads | Ads must not sit next to navigation or interactive controls, overlap content or mimic controls. | One adaptive banner, labelled "Ad", at the bottom of JARVIS's own Activity page; max 3 a day, 30 min apart; never during listening, commands, confirmations, numbers or the lock screen. No full-screen ads, nothing to close. |
| Consent | EEA/UK consent via a certified CMP; Firebase consent mode. | Google UMP: consent info refreshed; the form is never forced on screen (no ads until answered); "Ad privacy choices" in Settings. Firebase collection off until the user opts in; ad storage/personalisation signals denied; advertising ID and SSAID collection off. |
| External payments | Digital benefits must use Play Billing. | The UPI "Support" section is hidden in the Play build. |

## How a direct command reaches a tap (traced)

`WakeListener` (on-device Vosk) → `VoiceService.onWake` → `LocalTurn` (phone recogniser) →
`LocalRouter`/`NavRouter`/`CommandWords` (pure rules) → `NavActions` → `NumberOverlay.pick` →
`ControlService.click` → **`ActionGate.tap`** → `performAction`.
Every tap, typed text and global action, from any route (voice numbers, grid, YouTube/music
scripts, and in the GitHub build Gemini tools), passes `ActionGate` inside `ControlService`:
refuses on the lock screen, in protected apps (banking, UPI, wallets, password managers, Play
Store, Settings, JARVIS itself), on password/PIN/OTP fields and payment buttons; Send, Call,
Delete, Book, Share and similar need a single-use approval that only JARVIS's Allow card creates
after a finger presses it (60 s, one control). Screen text, notifications, web pages, media audio
and model output can't create an approval. Unit tests: `ActionGateTest`, `NumberLabelsTest`.

## Security and privacy audit (28 Nov 2026)

- Exported components: only `MainActivity` (launcher and ASSIST). Services, receivers and the new
  `UnlockActivity` are not exported. Accessibility service is protected by `BIND_ACCESSIBILITY_SERVICE`.
- Backups: `allowBackup=false`; data-extraction rules exclude everything.
- Secrets: the Gemini key is encrypted with an Android Keystore key. No keys, keystores,
  google-services.json or PEM files are in git (`.gitignore` covers them). Signing passwords come
  from the macOS Keychain at build time only.
- Network: HTTPS/WSS only (Gemini, Open-Meteo, AdMob, Firebase, Play, your verification server).
- Logs: the diagnostic log holds timings and states only; no words, screen text, labels, keys or
  purchase tokens (checked by grep after removing the temporary test logging).
- Not claimed: that the app is hack-proof or bug-free.

## Builds

- Release App Bundle: `./gradlew :app:bundlePlayRelease` with `SHILEX_KEYSTORE` and
  `SHILEX_KEYSTORE_PASSWORD` set (as `scripts/android_release.py` does). Built locally on 28 Nov
  2026, signed with the existing JARVIS key (use it as the **upload key**; enrol in Play App
  Signing).
- GitHub APK: `:app:assembleGithubRelease`, same key, so it updates 0.1.0 in place.
- A Play-installed copy is signed by Google's app-signing key, so the GitHub APK and the Play
  version can't update each other; users switching must uninstall first (losing local data).

## What you must set up (accounts)

1. **Play Console**: create the app (package `app.shilex.android`), enrol in Play App Signing,
   upload the AAB to Internal testing. If your developer account is personal and newer than
   13 Nov 2023: closed test with ≥12 testers opted in for 14 continuous days before production.
2. **Ad-free pass**: Monetize → Subscriptions → product id `ad_free_pass` → base plan id
   `prepaid-12-months`, type **Prepaid**, duration 12 months, price ₹99 (Play shows local prices).
3. **Verification server** (`server/verify-purchase/`): create a Google Cloud project, a service
   account, link it in Play Console → Users and permissions (view financial data, manage orders),
   run `make_keys.py`, store the private key in Secret Manager, deploy `main.py` (Cloud Run
   functions), then put `PURCHASE_VERIFY_URL=https://…` and `PURCHASE_VERIFY_PUBLIC_KEY=…` in
   `~/.gradle/gradle.properties`. Until then the Buy button stays hidden. Optional later: Real-time
   developer notifications for faster refund handling (the app already re-checks daily).
4. **AdMob**: create the app and one banner unit; set `ADMOB_APP_ID` and `ADMOB_BANNER_ID` in
   `~/.gradle/gradle.properties` (test IDs are used otherwise). Link AdMob to the Play listing.
   Set up the EEA/UK consent message (Privacy & messaging).
5. **Firebase**: add an Android app `app.shilex.android`, download `google-services.json` to
   `app/` (never commit it). Without it, statistics are simply off. In GA4: mark `command_done`
   as a key event; weekly active users with `command_done` (`result = ok`), cohort retention on
   `command_done`, success rate = ok/(ok+failed), `duration` buckets, `ad_free_verified`.
   Firebase's own `user_engagement` is on-screen time; idle background listening isn't counted.
6. **Gemini key for reviewers**: create a separate Google Cloud project with a Gemini API key
   restricted to the Generative Language API, a small quota and a budget alert; give it only in
   Play Console → App content → App access; delete it after review. Never use your personal key.

## Drafts for Play Console

### Store listing
- **Title:** JARVIS: Hands-free Voice Assistant
- **Short description:** Use your phone by voice in English, Hindi and Indian languages. Hands-free.
- **Full description:**
  JARVIS lets you use your phone with your voice. Say "Hey Jarvis", then: open YouTube and play a
  video, go back, go home, scroll down, or say "show numbers" and pick any button by its number.
  It understands English, Hindi and Hinglish, and navigation words in Gujarati, Marathi, Bengali,
  Tamil, Telugu, Kannada, Malayalam, Punjabi and Urdu.
  - Hands-free mode: the wake word works in every app and comes back after each command.
  - Private by design: the wake word, voice navigation and simple commands run on your phone.
  - Ask anything else with your own Google Gemini key (optional).
  - Safe: Send, Call, Delete and Book always wait for a person to tap Allow; JARVIS never pays,
    never types passwords, PINs or codes, and never unlocks your phone.
  - All accessibility features are free. An occasional small ad can be removed with a ₹99 pass
    for 12 months (no automatic renewal).
- **Category:** Tools (or Productivity). **Contains ads:** Yes. **In-app purchases:** Yes.

### Accessibility declaration (Permissions declaration form)
- Core feature using the API: hands-free voice navigation. The user says a command; JARVIS
  performs that one action with Android's Accessibility API: global Back/Home, scroll, and tapping
  the control the user picked by its on-screen number (or a numbered grid square). It reads which
  controls are on screen to place the numbers; this stays on the device, isn't stored or sent.
- No autonomous actions: no AI model chooses or performs taps; each action follows a fixed rule
  from the user's own command. Risky actions (send, call, delete, book) require a physical tap on
  Allow; payments, passwords and protected apps are refused.
- `isAccessibilityTool`: not declared.
- **Demo video (≤ 2 min):** show the disclosure screen and turning the service on; "Hey Jarvis,
  open YouTube and play a video"; "Hey Jarvis, go back"; "Hey Jarvis, show numbers" → "number
  three"; a Send button showing the Allow card and "Hey Jarvis, cancel"; the Settings app being
  refused; "Hey Jarvis, hands-free off" removing the notification.

### Foreground service (microphone) declaration
Purpose: listen for the wake phrase on the device while the user is in other apps, after the
user turns on Hands-free mode or the wake word. Visible notification with Turn off; stopping by
voice. Demo video: turn on hands-free, show the notification, say the phrase from YouTube.

### Data safety form (Play build)
- **Collected:** App activity → App interactions (command type, success, coarse duration) and
  Purchase history (verified pass), only if the user opts in to usage statistics; Device or other
  IDs (Firebase app-instance ID; advertising ID by AdMob for ads); App info and performance
  (diagnostics: none sent). Purpose: analytics; advertising (AdMob); app functionality (purchase
  verification).
- **Shared:** advertising ID and device data with Google AdMob for ads.
- **Voice / audio:** processed on device for the wake word and commands; sent to Google Gemini
  only when the user uses Gemini with their own key (disclose under Audio → Voice or sound
  recordings: "processed ephemerally, not stored by the developer"), and to the phone's speech
  service only if the user enables it.
- **Optional:** usage statistics yes (off by default). **Encrypted in transit:** yes.
  **Deletion:** data on device deleted on uninstall; Analytics reset when statistics are turned off.

### Ads declaration
Contains ads: Yes (AdMob banner on one in-app page; none in voice flows or overlays).

### Content rating (IARC questionnaire)
Utility/assistant app; no violence, sexual content, gambling or user-generated content shared
publicly; shares location: no; digital purchases: yes. Expected rating: Everyone / 3+.

### Reviewer access (App access)
"No login needed. Hands-free and voice navigation work without a key: Settings → Hands-free mode
→ on; Settings → Phone control → Turn on. Say 'Hey Jarvis', wait for the beep, then 'go back',
'show numbers', 'number two'. For Gemini questions, use this test key (restricted, temporary):
<paste reviewer key>. Ad-free pass: license testers can buy the ₹99 prepaid plan in test mode."

## Licensing to sort out before a monetised release

- **Open-Meteo** (weather): its free API is for non-commercial use. A Play build with ads or a
  paid pass is commercial: buy an Open-Meteo plan or switch provider before release.
- **GPL-3.0 + Google SDKs**: you own the copyright, so you can ship the Play build with Google's
  proprietary SDKs. If outside contributors' GPL code is ever merged, get their agreement first.
- **Wake word**: release builds use the Apache-2.0 Vosk model; the non-commercial openWakeWord
  model must stay out of every release.

## Needs Google's judgment

- Whether the fixed YouTube/music "press Play" scripts are acceptable as rule-based automation.
- Whether the declared Accessibility use is approved without `isAccessibilityTool`.
- Microphone foreground service from the Accessibility service after reboot on Android 14+.

## Ads change (28 Nov 2026): GitHub APK too, banners + full-screen

- Both builds now carry AdMob (`store/Ads.kt`). The GitHub APK has no ad-free pass (Play Billing
  needs a Play install). AdMob's help says apps not publicly listed in a supported store get
  limited ad serving, so expect low fill until the Play listing exists and is linked in AdMob
  (support.google.com/admob/answer/9363762, /9776740).
- Full-screen (interstitial): preloaded; shown only right after a conversation ends while
  JARVIS's screen is in front; at least 2 conversations apart, 30 min apart, 2 a day; never in
  hands-free mode (on the test phone the Back key did not close it, only the ✕ did), never for
  pass holders. AdMob guidance: natural breaks, no more than one per two user actions
  (support.google.com/admob/answer/6066980).
- Fixed: Google's consent check (UMP) was never called, so `canRequestAds()` stayed false and no
  banner could load. It now runs when the app opens.
- Real IDs: set `ADMOB_APP_ID`, `ADMOB_BANNER_ID`, `ADMOB_INTERSTITIAL_ID` in
  `~/.gradle/gradle.properties`; without them the builds use Google's test IDs.
- The Play Data safety form and the privacy policy must say ads are shown and that the
  advertising ID is used by AdMob (PRIVACY.md updated).

## Lock screen and typed commands (30 Nov 2026)

- New permission `CALL_PHONE` (both builds), used only for a call confirmed by voice on a locked
  phone (`CommsTools.lockedCall`; the phone itself checks "Call <name>?" was asked for that number
  within 60 s). Unlocked calls still open the dialer. `android.hardware.telephony` is declared not
  required. Play: CALL_PHONE is a normal runtime permission (not the restricted SMS/Call Log group);
  mention it in the store listing and Data safety (no data collected by it).
- Lock-screen use (`control/LockedUse`): on by default, Settings → Lock screen. Only safe tools and
  confirmed calls; everything personal answers "unlock first"; habits are not sent to Gemini.
- Typed requests (Home "Type to JARVIS", the orb's box) go through the phone's command path first
  (`LocalTurn.typed`), so phone commands work offline and without a key.
