<div align="center">

# Still Dialer

#### A monochrome, network-free dialer for Android.

part of the [still](STILL.md) family. the pact governs every line of code in this repo.

<br>

<img src="docs/screenshots/dialpad.png" width="150" alt="Dial pad — large monospace digits, lowercase call verb, contact matches above the keypad">&nbsp;<img src="docs/screenshots/calllog.png" width="150" alt="Call log — display name in serif, direction glyph and timestamp in mono caption">&nbsp;<img src="docs/screenshots/incall.png" width="150" alt="In-call surface — caller name, elapsed time, mute / keypad / speaker / hang up verbs">&nbsp;<img src="docs/screenshots/screening.png" width="150" alt="Screening rules — one pattern per line with tap-to-cycle silence / reject actions">&nbsp;<img src="docs/screenshots/settings.png" width="150" alt="Settings — font preset, time format, haptics, screening rules, blocked numbers, export call log">

<br>

</div>

---

Still Dialer is a minimalist, privacy-first Android dialer. It is monochrome, OLED-first, text-first, and the sixth member of the Still ecosystem after [Still](../still-launcher), [Still Notes](../still-notes), [Still Cal](../still-cal), [Still Contacts](../still-contacts), [Still Clock](../still-clock), and [Still SMS](../still-sms). Same temperament, same fonts, same refusal to phone home — and the long-awaited partner to Still SMS in replacing the AOSP defaults on a GrapheneOS profile.

It declares no internet permission. It ships no analytics. It depends on neither Firebase nor Google Play Services. There is no CNAM lookup, no TrueCaller-style cloud spam database, no contact sync. Block lists and screening rules live as plaintext JSON in `filesDir/`; the call log round-trips to `.csv` via SAF. It runs on any Android device from API 26 up, and is designed for [GrapheneOS](https://grapheneos.org).

## What Still Dialer does

- A **dial pad** as the home screen — a 3×4 grid of large monospace digits, `*` and `#` included, with the number-entry display above and a centered `call` verb below. Long-press `0` for `+`. Long-press `1` to fire the carrier voicemail URI.
- **Outbound calling** via `TelecomManager.placeCall`, deferring to the platform's PSTN `ConnectionService` for the actual routing — Still Dialer never opens an audio path of its own.
- **Contact search from the dial pad** — type 2+ digits and matching contacts appear above the keypad, by phone-number prefix or T9-encoded name; tap a match to call directly.
- A **call log** read straight from the system `CallLog.Calls` provider — no local mirror, no drift. Each row shows display name (or raw number) in serif, a mono direction glyph (`→` / `←` / `✗`), timestamp, and duration. Long-press for `call` / `text` / `block`.
- A **full-screen incoming-call surface and active-call UI** via `InCallService` — caller name and state at the top, footer verbs for `answer` / `decline` while ringing and `mute` / `keypad` / `speaker` / `hang up` while connected. Long-press the duration to copy it to the clipboard.
- A **voicemail-waiting count surface** — when the carrier's MWI count is non-zero, the dial pad shows a tappable `voicemail / N new` row that fires the carrier voicemail URI. No transcription, no carrier-private APIs.
- A **`CallScreeningService`** with two policies, both hot-reloaded from disk on every inbound call:
  - **block list** — exact-match on E.164-normalized numbers; matched calls are silently logged and dropped.
  - **screening rules** — regex patterns with `silence` or `reject` actions; importable from plaintext via SAF. On Android 10+ `silence` keeps the call visible but mutes the ringtone; on Android 8/9 the platform has no silence API, so Still blocks the call without reject and leaves the log/notification visible.
- **CSV export** of the call log (`still-dialer-YYYY-MM-DD.csv`) via SAF — `cat`-able by design.
- A **multi-SIM picker** on devices with more than one call-capable subscription.
- **Default-dialer role request** via `RoleManager.ROLE_DIALER` on API 29+, falling back to `ACTION_CHANGE_DEFAULT_DIALER` below that. A persistent banner explains why the role is required when it isn't held; a `make default dialer` row in settings re-prompts.
- Font presets shared with the rest of the ecosystem: **System**, **Editorial**, **Terminal**, **Grotesk**.

## What Still Dialer refuses to do (and what it asks for honestly)

| Refused / asked | Why |
| --- | --- |
| `INTERNET` permission | Refused. The app has no networking dependency. No CNAM lookups, no cloud spam databases, no contact sync. |
| `RECORD_AUDIO` permission | Refused. AOSP 10+ blocks the audio APIs needed for call recording without root; faking the affordance would mislead. |
| Media / location / Bluetooth permissions | Refused. Telecom routes the call audio for us; no broad media scope, no location, no Bluetooth-state access. |
| `WRITE_CALL_LOG` permission | Refused. Telecom writes blocked-call entries on our behalf via `setRejectCall(true)` — we never write the call log directly. |
| Firebase, GMS, analytics, AI SDKs, telemetry of any kind | Refused. AndroidX + Compose + DataStore only. |
| CNAM lookups, TrueCaller-style cloud spam scoring | Refused. Local regex / prefix rules only — the user authors the policy. |
| Call recording | Refused. AOSP 10+ blocks the audio APIs without root. |
| Visual voicemail | Refused. Carrier-proprietary APIs. Long-press `1` fires the carrier voicemail URI and the MWI count surfaces directly. |
| Favorites carousel, contact-photo grid, avatar glow, background animations | Refused. The dial pad is the dial pad. |
| Conference UI, call merging, hold music | Refused. The system Telecom UI handles less-common operations; we don't reinvent it. |
| Widgets, app shortcuts, quick-settings tiles, foreground services | Refused. Nothing runs while the app is closed except the role-bound services. |
| **`CALL_PHONE`** | **Asked, honestly.** Required to place outgoing calls via `TelecomManager.placeCall`. |
| **`READ_CALL_LOG`** | **Asked, honestly.** Required to render the recents list. |
| **`READ_CONTACTS`** | **Asked, honestly.** Required to resolve numbers → display names from `ContactsContract` and back the dial-pad T9 / prefix search. |
| **`READ_PHONE_STATE`** | **Asked, honestly.** Required for multi-SIM detection and in-call state for the UI. |
| **`MANAGE_OWN_CALLS`** | **Asked, honestly.** Required for `InCallService` to bind. |
| **`ANSWER_PHONE_CALLS`** | **Asked, honestly.** Required to accept calls from the in-call UI (API 26+). |
| **`POST_NOTIFICATIONS`** | **Asked, honestly.** Android 13+ requires runtime grant for the incoming-call heads-up and the ongoing-call sticky. |

None of these involve the network. None pull a third-party SDK.

## Privacy posture, in code

| File | What it guarantees |
| --- | --- |
| `app/src/main/AndroidManifest.xml` | Seven permissions declared (the asks above); no `INTERNET`, no `RECORD_AUDIO`, no `WRITE_CALL_LOG`, no media-scope, no location, no Bluetooth, no biometrics. Four manifest entries for the default-dialer role: ACTION_DIAL activity (tel: + chooser shapes), InCallService, CallScreeningService. |
| `app/src/main/res/xml/data_extraction_rules.xml` | Excludes every sharedpref / file / database domain from cloud backup and device transfer. |
| `app/build.gradle.kts` | Dependencies only on AndroidX, Compose, and DataStore — no Firebase, no GMS, no analytics SDK, no spam-database client. |
| `app/src/main/java/dev/chuds/stilldialer/data/BlockListRepository.kt` | Plaintext JSON in `filesDir/blocked.json`, normalized E.164. The screening service checks the list before allowing any call through. |
| `app/src/main/java/dev/chuds/stilldialer/data/ScreeningRulesRepository.kt` | Plaintext JSON in `filesDir/screening-rules.json`. Regex patterns + `silence` / `reject` actions. Hot-reloaded on every inbound call. |
| `app/src/main/java/dev/chuds/stilldialer/screening/StillCallScreeningService.kt` | Local-only screening. `onScreenCall` consults the block list and rules; no network call, no provider write — Telecom logs blocked calls on our behalf. |

## Architecture

```text
MainActivity
└── StillDialerApp                              single-Activity Compose shell, hand-rolled router
    ├── CallLogRepository                       ContentResolver bridge for CallLog.Calls,
    │                                           ContentObserver-backed Flow
    ├── ContactsRepository / ContactNameResolver  ContactsContract bridge + PhoneLookup
    ├── BlockListRepository                     plaintext JSON, normalized E.164
    ├── ScreeningRulesRepository                plaintext JSON, regex + action
    ├── VoicemailCountRepository                MWI count surface
    ├── SimRepository                           multi-SIM detection via SubscriptionManager
    ├── CallPlacer                              TelecomManager.placeCall, SIM-aware
    ├── DialerRoleHelper                        RoleManager wrapper (API 29+ + fallback)
    ├── CsvExporter                             call log → .csv via SAF
    ├── PreferencesRepository                   DataStore — font preset, 24h, haptics
    ├── incall
    │   ├── StillInCallService                  Telecom binding, call-state surface
    │   ├── CallStateRepository                 single source of truth for active calls
    │   ├── InCallActivity                      full-screen, showWhenLocked + turnScreenOn
    │   ├── InCallActionReceiver                notification answer / decline / hang-up
    │   └── StillNotifications                  incoming heads-up + ongoing sticky channels
    ├── screening
    │   └── StillCallScreeningService           hot-reload block list + rules → CallResponse
    └── Compose surfaces
        ├── ui/dialpad/DialPadScreen            keypad, entry display, contact matches, call verb
        ├── ui/calllog/CallLogScreen            recents list, direction glyphs, long-press sheet
        ├── ui/incall/InCallScreen              ringing + active call surface
        ├── ui/screening/ScreeningRulesScreen   patterns + action cycle, SAF import
        ├── ui/blocklist/BlockListScreen        numeric entry, list, long-press remove
        ├── ui/settings/SettingsScreen          single-scroll, six rows
        └── ui/components                       StillDivider, StillVerb, StillMenuItem,
                                                StillInitialDisc, StillActionSheet
```

Kotlin, Jetpack Compose, AGP 9.2.1, Gradle Kotlin DSL. The repository owns every `ContentResolver` call; the Compose layer never touches a cursor. The router is a hand-rolled `sealed interface Route { ... }` — no `androidx.navigation`. **Critically, we do NOT implement `ConnectionService`** — the platform's PSTN ConnectionService handles all call routing; Still Dialer is UI plus screening, nothing more.

## Gestures

| Gesture | Effect |
| --- | --- |
| Tap a digit on the dial pad | Append to the entry display |
| Long-press `0` | Insert `+` |
| Long-press `1` | Fire the carrier voicemail URI |
| Long-press the entry display | Paste from clipboard |
| Tap a contact match above the keypad | Place the call directly |
| Tap `call` | Place the call via `TelecomManager.placeCall` |
| Tap a call-log row | Re-dial that number |
| Long-press a call-log row | Action sheet — `call` / `text` / `block` |
| Tap `answer` / `decline` (ringing) | Telecom answer or reject |
| Tap `mute` / `keypad` / `speaker` (in call) | Toggle the corresponding state |
| Tap `hang up` (in call) | Telecom disconnect |
| Long-press the elapsed-time readout | Copy duration to clipboard |
| Tap a rule's action label (screening) | Cycle `silence` → `reject` |
| Tap `import` (screening) | SAF picker for a plaintext rule list |
| System back | One step back along the route stack; on the in-call surface, no-op |

## Design language

- OLED black background. Soft white primary text. Gray secondary text. Hairline (`#232320`) dividers.
- Serif for the call-log display name, the in-call caller name, and the entry display when it resolves to a contact. Sans-serif for chrome and body. Monospace for the dial-pad digits, direction glyphs, timestamps, captions, and the `still dialer` brand mark.
- Lowercase for verbs (`call`, `hang up`, `answer`, `decline`, `mute`, `keypad`, `speaker`, `voicemail`, `block`, `add`, `remove`, `import`, `export call log`, `make default dialer`, `back`). Title case only for things the user typed or a contact's name.
- No ripple. 60ms opacity fade only. No bouncy motion, no accent color, no avatar glow.
- The dial pad is text-only — phone-icon-free. The `call` verb is bordered text, centered.
- No favorites carousel, no avatar disc on call-log rows. Initials in a 1-bit circle where a name resolves.
- Open-source fonts shipped under their respective OFL licenses: IBM Plex Mono, Inter, Cormorant Garamond, Instrument Serif, Space Grotesk.

## File-format reference

**Block list** (`filesDir/blocked.json`):
```json
{"blocked": ["+15551234567", "+15552223333"]}
```

**Screening rules** (`filesDir/screening-rules.json`):
```json
{
  "rules": [
    {"pattern": "^\\+1800", "action": "silence"},
    {"pattern": "^\\+1900", "action": "reject"}
  ]
}
```

**Rule import** (any plaintext file via SAF) — one rule per line, format `<pattern>  <action>`. Lines without an action default to `silence`. `#` comments and blank lines are skipped.

**Call-log export** (`still-dialer-YYYY-MM-DD.csv`):
```
timestamp,direction,number,name,duration_sec
2026-04-12T14:32:01,outgoing,+15551234567,Alice,42
2026-04-12T15:10:55,missed,+18005551212,,0
```

## Build and install

Requirements: **JDK 17**, the **Android SDK** with `platforms;android-36` and `build-tools;36.0.0`. The Gradle wrapper (9.4.1) is bundled.

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The app appears as **still dialer** in the launcher. On first launch, tap `make default dialer` in the banner — or open **Settings → Apps → Default apps → Phone app** and choose Still Dialer — to grant the role. Without it, the in-call surface and screening service do not bind and the app behaves as a read-only call-log viewer.

`minSdk = 26`, `targetSdk = 36`. Targets the AOSP Pixel 8a emulator and GrapheneOS Pixel 8 / 9.

## Notes for GrapheneOS

Still Dialer depends on no part of Google Play Services and declares only the seven call / contacts / phone-state / notifications permissions listed above, so it runs cleanly on a fresh GrapheneOS profile. The default-dialer role grants the privileges needed to bind `InCallService` and `CallScreeningService`; the carrier-side `ConnectionService` is platform-resident on every supported Pixel.

## Status

Pre-1.0. Builds against AGP 9.2.1 / Kotlin 2.3.21 / `compileSdk 36`. Verified via `./gradlew :app:assembleDebug`, install, and emulator interaction:

- 0.1 — dial pad, outbound calls, call log, default-dialer role.
- 0.2 — `InCallService`, full-screen incoming UI, active-call UI.
- 0.3 — `CallScreeningService`, block list, regex rules.
- 0.4 — settings, CSV export, multi-SIM picker, README.
- **0.5 — voicemail-count surface, contact search from dial pad. ← you are here**.

Roadmap: 1.0 = carrier gauntlet pass on Verizon, T-Mobile, AT&T, Mint US; speaker / mute / hold round-trip; screening doesn't swallow legitimate calls. See [SPEC.md](SPEC.md) for the design spec, decision matrix, and full permission rationale.

## License

MIT. See [`LICENSE`](LICENSE).
