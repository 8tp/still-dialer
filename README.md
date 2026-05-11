# still-dialer

A monochrome, network-free dialer for GrapheneOS. Replaces the AOSP Dialer
in the system role. Differentiates by removal, not by addition.

Part of the **still-** family (still-launcher, still-notes, still-sms,
still-clock, still-contacts).

## the pact

- **No `INTERNET` permission.** Manifest-enforced. No CNAM lookups, no
  TrueCaller-style cloud spam databases, no contact sync.
- **No Firebase, GMS, analytics, telemetry, crash reporters.** AndroidX +
  Compose + DataStore only.
- **Plaintext export forever.** Call log round-trips to `.csv`. Block list
  and screening rules live as plaintext JSON in `filesDir/`.
- **Monochrome, OLED-true black.** `#000000` background, `#ECEBE7`
  foreground. No accent color. No Material ripple.
- **Lowercase verbs.** "call", "hang up", "voicemail", "block", "import".
- **One screen per concept.** Settings is a single scroll.

## what it ships (0.5)

- Dial pad, place outbound calls via `TelecomManager.placeCall`.
- Contact search from the dial pad — type 2+ digits and matching contacts
  appear above the keypad, by phone-number prefix or T9-encoded name.
- Voicemail-waiting count surface — when the carrier's MWI count is non-
  zero, the dial pad shows a tappable "voicemail / N new" row that fires
  the carrier voicemail URI (no transcription, no carrier-private APIs).
- Call log read straight from the system `CallLog.Calls` provider — no
  local mirror, no drift.
- Full-screen incoming-call surface and active-call UI via `InCallService`
  (mute, keypad, speaker, hang up).
- `CallScreeningService` with two policies, both hot-reloaded from disk on
  every inbound call:
  - **block list** — exact-match on E.164-normalized numbers; matched calls
    are silently logged and dropped.
  - **screening rules** — regex patterns with `silence` (rings on, no
    sound) or `reject` (logged + dropped) actions; importable from
    plaintext via SAF.
- CSV export of the call log (`still-dialer-YYYY-MM-DD.csv`) via SAF.
- Multi-SIM picker on devices with more than one call-capable subscription.
- Default-dialer role request (`RoleManager.ROLE_DIALER` on API 29+, falls
  back to `ACTION_CHANGE_DEFAULT_DIALER`).

## what it deliberately does not ship

- No favorites carousel on the dial pad.
- No call recording (AOSP 10+ blocks the audio APIs without root).
- No visual voicemail (carrier-proprietary). Long-press `1` fires the
  carrier voicemail URI.
- No spam scoring or cloud lookup. Local regex / prefix rules only — the
  user authors the policy.

## permissions

| permission | why |
|---|---|
| `CALL_PHONE` | place outgoing calls via `TelecomManager.placeCall` |
| `READ_CALL_LOG` | render the recents list. Telecom writes blocked-call entries on our behalf via `setRejectCall(true)` so we never need `WRITE_CALL_LOG`. |
| `READ_CONTACTS` | resolve numbers → display names from `ContactsContract`; back the dial-pad search (T9/number filter) |
| `READ_PHONE_STATE` | multi-SIM detection, in-call state for the UI |
| `MANAGE_OWN_CALLS` | required for `InCallService` |
| `ANSWER_PHONE_CALLS` | accept calls from the in-call UI (API 26+) |
| `POST_NOTIFICATIONS` | incoming-call heads-up + ongoing-call sticky (Android 13+) |

No `INTERNET`. Verifiable in `app/src/main/AndroidManifest.xml`.

## build

Standard Android Studio / Gradle. Requires JDK 17+.

```
./gradlew :app:assembleDebug
./gradlew :app:installDebug
```

`minSdk = 26`, `targetSdk = 36`. Targets the AOSP Pixel 8a emulator and
GrapheneOS Pixel 8 / 9; the carrier gauntlet (Verizon, T-Mobile, AT&T,
Mint, Bluetooth round-trip) is reserved for 1.0 — see [SPEC.md](SPEC.md).

After install, in **Settings → Apps → Default apps → Phone app**, choose
"Still Dialer". The in-app settings screen exposes the same role request
as a one-tap shortcut.

## file format reference

**Block list** (`filesDir/blocked.json`):
```
{"blocked": ["+15551234567", "+15552223333"]}
```

**Screening rules** (`filesDir/screening-rules.json`):
```
{
  "rules": [
    {"pattern": "^800",     "action": "silence"},
    {"pattern": "^\\+1900", "action": "reject"}
  ]
}
```

**Rule import** (any plaintext file via SAF) — one rule per line, format
`<pattern>  <action>`. Lines without an action default to `silence`.
`#` comments and blank lines are skipped.

**Call log export** (`still-dialer-YYYY-MM-DD.csv`):
```
timestamp,direction,number,name,duration_sec
2026-04-12T14:32:01,outgoing,+15551234567,Alice,42
2026-04-12T15:10:55,missed,+18005551212,,0
```

## roadmap

- **0.1** — dial pad, outbound calls, call log, default-dialer role.
- **0.2** — `InCallService`, full-screen incoming UI, active-call UI.
- **0.3** — `CallScreeningService`, block list, regex rules.
- **0.4** — settings export, multi-SIM picker, README.
- **0.5** — voicemail-count surface, contact search from dial pad. _(this release)_
- **1.0** — gauntlet pass on Verizon, T-Mobile, AT&T, Mint; speaker / mute
  / hold round-trip; screening doesn't swallow legitimate calls.

See [SPEC.md](SPEC.md) for the design spec, decision matrix, and full
permission rationale.

## license

MIT. See [LICENSE](LICENSE).
