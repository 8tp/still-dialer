# still-dialer — spec

A monochrome, network-free dialer for GrapheneOS. Replaces AOSP Dialer in the
system role. Differentiates by removal, not by addition.

## the pact (inherited from the still family)

- **No `INTERNET` permission.** Manifest-enforced. No CNAM lookups, no
  TrueCaller-style cloud spam DBs, no contact sync.
- **No Firebase, GMS, analytics.** AndroidX + Compose + DataStore only.
- **Plaintext export forever.** Call log round-trips to `.csv`.
- **Monochrome, OLED-true black.** `#000` background, `#ECEBE7` foreground.
  No accent color. No ripple — 60 ms opacity fade only.
- **Lowercase verbs.** "call", "hang up", "voicemail", "block", "search".
- **One screen per concept.** Settings is a single scroll.

## what we explicitly do not ship

- **No favorites carousel on the dial pad.** Single biggest visual-noise
  source in AOSP/Fossify/Simple dialers. Cut it.
- **No call recording.** AOSP 10+ blocked the audio APIs without root.
  Document the limitation in About. Reference
  [CallRecorder](https://gitlab.com/axet/android-call-recorder) as "why we
  don't".
- **No visual voicemail.** Visual VM is carrier-specific and proprietary
  (Verizon, T-Mo each have their own private APIs). Show the count from the
  voicemail intent and tap-to-dial `*86` / `*123` / `voicemail:` URI; let the
  carrier handle the rest.
- **No spam scoring or cloud lookup.** Local regex/prefix rules only. User
  authors the policy.
- **No contact photos in the call log.** Initials in a 1-bit circle.
- **No background calling animations, no avatar glow, no fancy transitions.**
- **No "Hold music" / "Call merging" / "Conference UI".** Use the system
  Telecom UI for these less-common operations — we don't reinvent it.

## screens

Four screens.

### `DialPadScreen` (default tab)
- Top: numeric entry display. Tappable to position cursor; long-press to
  paste.
- Body: 3×4 grid of large monospace digits. `*` and `#` included.
  Long-press `0` → `+`. Long-press `1` → voicemail (carrier-default).
- Below the grid: `call` verb (centered, bordered, per pact). Phone-icon-free,
  text-only.
- Above the grid (when search query starts to look like a name): inline list
  of contact matches with phone numbers. Tap a match → calls directly.
- Backspace verb in the top-right of the display row.

### `CallLogScreen` (tab)
- Vertical list of recent calls, newest first.
- Each row: display name (or raw number), call direction (`→`/`←`/`✗` for
  outgoing/incoming/missed in monospace), timestamp, duration.
- Long-press → `call` / `text` / `block`.

### `ContactsScreen` (tab) — optional, may live in still-contacts only
Either a slim mirror of still-contacts (read-only) **or** a deep link out to
still-contacts via `ACTION_PICK`. Lean Still = deep link out, no duplicate UI.
Decision: ship as deep link only.

### `InCallScreen` (full-screen, from `InCallService`)
- Title: caller display name (or raw number).
- Below title: state (`ringing`, `connecting`, `00:42`).
- Body: minimal — display only.
- Footer verbs: `answer` + `decline` (incoming) or `mute` / `keypad` / `speaker`
  / `hang up` (in call).
- Long-press the duration to copy the call duration to clipboard.

### `SettingsScreen`
Single scroll, six rows.
- font preset (cycle)
- 24-hour timestamps (toggle)
- haptic feedback (toggle)
- screening rules (opens `ScreeningRulesScreen`)
- blocked numbers (opens `BlockListScreen`)
- export call log (SAF picker, default suggested name `still-dialer-YYYY-MM-DD.csv`)

### `ScreeningRulesScreen`
- List of regex/prefix rules, one per line, plus an `add` verb.
- Each rule: pattern + action (`silence` / `reject`).
- An import button reads a plaintext list (one rule per line) via SAF.
- Patterns hot-reload `CallScreeningService`.

### `BlockListScreen`
Same shape as still-sms's BlockListScreen. Numeric entry, list view,
long-press to remove. Shared logic via a `still-block` module if we end up
needing one — for now, copy.

## required manifest declarations

To be eligible for `RoleManager.ROLE_DIALER`
([Android docs](https://developer.android.com/develop/connectivity/telecom/dialer-app)):

```xml
<!-- 1. Activity for ACTION_DIAL + tel: scheme -->
<activity android:name=".MainActivity"
    android:exported="true">
    <intent-filter>
        <action android:name="android.intent.action.DIAL" />
        <category android:name="android.intent.category.DEFAULT" />
        <category android:name="android.intent.category.BROWSABLE" />
        <data android:scheme="tel" />
    </intent-filter>
    <intent-filter>
        <action android:name="android.intent.action.DIAL" />
        <category android:name="android.intent.category.DEFAULT" />
    </intent-filter>
    <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LAUNCHER" />
    </intent-filter>
</activity>

<!-- 2. InCallService — required for the default dialer role -->
<service android:name=".incall.StillInCallService"
    android:permission="android.permission.BIND_INCALL_SERVICE"
    android:exported="true">
    <meta-data
        android:name="android.telecom.IN_CALL_SERVICE_UI"
        android:value="true" />
    <meta-data
        android:name="android.telecom.IN_CALL_SERVICE_RINGING"
        android:value="true" />
    <intent-filter>
        <action android:name="android.telecom.InCallService" />
    </intent-filter>
</service>

<!-- 3. CallScreeningService — for blocking + screening rules -->
<service android:name=".screening.StillCallScreeningService"
    android:permission="android.permission.BIND_SCREENING_SERVICE"
    android:exported="true">
    <intent-filter>
        <action android:name="android.telecom.CallScreeningService" />
    </intent-filter>
</service>
```

**Critically: we do NOT implement `ConnectionService`.** Let the telephony
PSTN ConnectionService handle actual call routing. We just provide UI.

## permissions

| permission | why |
|---|---|
| `CALL_PHONE` | place outgoing calls |
| `READ_CALL_LOG` | render call log. Telecom auto-writes `BLOCKED_TYPE` entries on our behalf when we return `setRejectCall(true)` — the screening service never inserts a call-log row directly, so `WRITE_CALL_LOG` isn't needed. |
| `READ_CONTACTS` | resolve numbers → display names |
| `READ_PHONE_STATE` | multi-SIM detection, in-call state for UI |
| `MANAGE_OWN_CALLS` | required for InCallService |
| `POST_NOTIFICATIONS` | Android 13+, incoming call heads-up |
| `ANSWER_PHONE_CALLS` | API 26+, accept calls from the in-call UI |

**Notably absent:** `INTERNET`, `RECORD_AUDIO`, `ACCESS_FINE_LOCATION`,
`BLUETOOTH_*` (Telecom routes audio for us), any biometrics.

## data layer

```
data/
  CallLogRepository.kt    // ContentResolver against CallLog.Calls
  BlockListRepository.kt  // filesDir/blocked.json (E.164 normalized)
  ScreeningRulesRepository.kt // filesDir/screening-rules.json
  PreferencesRepository.kt // DataStore
```

### call log
Read from `CallLog.Calls.CONTENT_URI`. Columns: `NUMBER`, `CACHED_NAME`,
`DATE`, `DURATION`, `TYPE`, `IS_READ`. We're the default dialer so writes
require no extra permission.

### block list + screening rules
Plaintext JSON in `filesDir/`. Both formats are `cat`-able and importable.

block list:
```json
{"blocked": ["+15551234567", "+15552223333"]}
```

screening rules:
```json
{
  "rules": [
    {"pattern": "^\\+1800", "action": "silence"},
    {"pattern": "^\\+1900", "action": "reject"}
  ]
}
```

### export
Walk the call log, write CSV to SAF:
```
timestamp,direction,number,name,duration_sec
2026-04-12T14:32:01,outgoing,+15551234567,Alice,42
2026-04-12T15:10:55,missed,+18005551212,,0
```

## in-call service

`StillInCallService extends InCallService`.

Key callbacks:
- `onCallAdded(Call)` — register a `Call.Callback`, launch `InCallActivity`
  via a full-screen `Notification` with `setFullScreenIntent`.
- `onCallRemoved(Call)` — dismiss notification, finish `InCallActivity` if
  visible.
- `Call.Callback.onStateChanged(state)` — push state into a shared
  `CallStateRepository` flow that `InCallScreen` consumes.

State machine reflected in the UI:
- `STATE_RINGING` — show `answer` / `decline`.
- `STATE_DIALING` / `STATE_CONNECTING` — show duration as `00:00`, only
  `hang up` verb.
- `STATE_ACTIVE` — show `mute` / `keypad` / `speaker` / `hang up`.
- `STATE_HOLDING` — show `resume` / `hang up`.
- `STATE_DISCONNECTING` / `STATE_DISCONNECTED` — finish.

Telecom owns audio routing. We call `setAudioRoute(ROUTE_SPEAKER)` etc., not
the AudioManager directly. Bluetooth: let Telecom enumerate via
`CallAudioState`.

**Multi-call handling:** if a second call arrives during an active call,
foreground the ringing caller so the existing `answer` / `decline` verbs act
on it. When that call leaves, republish the active or held call. No three-way
merge UI — Telecom system UI handles it.

## call screening

`StillCallScreeningService.onScreenCall(Call.Details)` returns
`CallResponse`:

- Number matches **block list** → `setDisallowCall(true).setRejectCall(true).setSkipNotification(true).setSkipCallLog(false)`.
  Logged silently as "blocked".
- Number matches a **screening rule** with `action: reject` → same as block.
- Number matches a **screening rule** with `action: silence` →
  `setSilenceCall(true)`. Rings on but doesn't make sound.
- Number is in contacts → `setSilenceCall(false)`. Default ring.
- Number is unknown and no rule matches → default ring.

**Anti-features deliberately omitted:**
- No "first-time unknown caller silenced" mode.
- No "auto-answer with prompt" mode.
- No machine-learned scoring.
- No phone-prefix country/region lookup beyond what the user authors.

Rules are reloaded from disk on every `onScreenCall` (small file, no perf
concern). Hot-reload from the rules editor without restarting the service.

## notifications

Two channels:
- `calls_incoming` (importance `HIGH`, full-screen-intent eligible) — incoming
  ringer notification, posts before our `InCallActivity` so locked devices
  still ring.
- `calls_ongoing` (importance `LOW`, ongoing) — sticky notification while a
  call is active so the user can hop back from another app.
- `voicemail` (importance `DEFAULT`) — count from the voicemail intent. Tap
  → dials `voicemail:`.

## reusable components from the still family

Copy verbatim from still-clock / still-sms:

- `ui/theme/StillColors.kt`, `StillTypography.kt`, `StillFontFamilies.kt`
- `ui/components/StillDivider.kt`, `StillMenuItem.kt`, `StillVerb.kt`
- `LocalHaptics`
- `PreferencesRepository` pattern
- Hand-rolled sealed-class router

Integrate with **still-contacts** via `ACTION_PICK` for contact picking from
the dial pad's search affordance.

Share with **still-sms**:
- `BlockListRepository` — same JSON schema, same file format. If both apps
  ship, this is a candidate for extraction into a `still-block` module, but
  start by copying and only DRY when the second app proves the shape.

## what we leave for future work

- **TTY/text-telephone support:** Telecom exposes `TTY_MODE_*` but it's a
  niche need. Defer.
- **Call screening DB import:** YACB-style offline community databases. Useful
  but adds an importer + a parser. Deferred to 1.1.
- **Voicemail transcription:** absolutely not. Network-required + accuracy
  bad.
- **Wear OS companion:** out of scope.

## release plan

- **0.1** — dial pad, place outgoing calls, read call log (no InCallService
  yet, falls back to AOSP UI for in-call). Useful for self-testing.
- **0.2** — InCallService, full-screen incoming UI, active call UI.
- **0.3** — CallScreeningService, block list, basic regex rules.
- **0.4** — Settings page, export, multi-SIM.
- **0.5** — Visual voicemail (count-only), contact search from dial pad.
- **1.0** — pass the gauntlet: incoming + outgoing reliably on Verizon, T-Mo,
  AT&T, Mint; speaker / mute / hold round-trip; CallScreening doesn't
  swallow legitimate calls.

## carrier / device gauntlet

Real-world testing needed:
- Pixel 8 / Pixel 9 (the GrapheneOS target hardware).
- Verizon US (CDMA quirks gone since 2024, but legacy MVNO subscriptions
  remain).
- T-Mobile US (most permissive).
- AT&T US.
- Mint / Tello / GiffGaff (MVNO quirks).
- Bluetooth headset: pair an AirPods Pro and a generic Sony headset; route
  audio in/out mid-call.
- Car Bluetooth (handsfree profile): incoming call from a contact, accept via
  car button.

## references

- [FossifyOrg/Phone](https://github.com/FossifyOrg/Phone) — primary reference
  for InCallService + multi-SIM patterns (GPL-3.0, actively maintained).
- [aj3423/SpamBlocker](https://github.com/aj3423/SpamBlocker) — best FOSS
  reference for `CallScreeningService` implementation and an offline rule
  engine.
- [Android Telecom dialer-app guide](https://developer.android.com/develop/connectivity/telecom/dialer-app)
- [Android RoleManager docs](https://developer.android.com/reference/android/app/role/RoleManager)
- [CallScreeningService API](https://developer.android.com/reference/android/telecom/CallScreeningService)

## license

MIT. Same hard commitment as the rest of the family. No relicensing. Archive
if unmaintained — never sell.
