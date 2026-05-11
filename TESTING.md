# still-dialer — real-device gauntlet

The carrier + hardware tests SPEC §carrier / device gauntlet calls out for
1.0. The emulator can't exercise any of this — it has no real modem, no
real audio routes, no carrier MWI, no Bluetooth pairing. Every row in this
document is something a human runs on a real device and ticks off.

Use the format below for each pass. One pass = one device on one network
(e.g. "Pixel 8 / Verizon / 2026-05-12"). Capture results in a dated copy
of this file under `testing/runs/` if you want a paper trail.

## device matrix

Run the suite at least once on each combination that ships:

| device          | OS                  | carrier             |
|-----------------|---------------------|---------------------|
| Pixel 8         | GrapheneOS latest   | Verizon             |
| Pixel 8         | GrapheneOS latest   | T-Mobile            |
| Pixel 9         | GrapheneOS latest   | AT&T                |
| Pixel 9         | GrapheneOS latest   | Mint / Tello / GiffGaff |
| Pixel 8a        | AOSP stock latest   | T-Mobile            |

Additional crosscut: at least one pass on a device with two active SIMs
(physical + eSIM) so the multi-SIM picker actually fires.

---

## A. default-dialer role acquisition

| # | step                                                                                          | expected                                                                 | pass |
|---|-----------------------------------------------------------------------------------------------|--------------------------------------------------------------------------|------|
| 1 | Fresh install. Open the app.                                                                   | Yellow banner "still dialer isn't your default phone app" on dial pad.   |      |
| 2 | Tap "make default".                                                                            | System role picker appears with Still Dialer in the list.                |      |
| 3 | Pick Still Dialer, return to app.                                                              | Banner gone. `dumpsys role` lists `dev.chuds.stilldialer` for `ROLE_DIALER`. |   |
| 4 | Reboot. Re-open the app.                                                                       | Banner still gone (role persists).                                       |      |

## B. outbound calls

For each carrier in the matrix:

| # | step                                                          | expected                                                                              | pass |
|---|---------------------------------------------------------------|---------------------------------------------------------------------------------------|------|
| 1 | Type a number known to ring (your other line).                | Digits appear in display, "call" verb enables.                                        |      |
| 2 | Tap "call".                                                   | Telecom places call. InCallActivity surfaces with "00:00" and "hang up" verb only.    |      |
| 3 | Other party answers.                                          | Timer starts ticking. Footer flips to mute / keypad / speaker / hang up two-row.      |      |
| 4 | Speak both directions.                                        | Audio bidirectional, no echo, no clipping.                                            |      |
| 5 | Tap "hang up".                                                | Activity dismisses. Call log row appears as "outgoing" with correct duration.         |      |

Repeat from a contact in the recents list and from the contact-search
match row on the dial pad.

## C. incoming calls

For each carrier:

| # | step                                                                                                     | expected                                                                       | pass |
|---|----------------------------------------------------------------------------------------------------------|--------------------------------------------------------------------------------|------|
| 1 | With the screen off and locked, have your other line ring you.                                           | Full-screen incoming surface, "answer" / "decline" verbs visible over lockscreen. |  |
| 2 | Tap "answer".                                                                                            | Call connects, footer flips to active controls, timer starts.                    |    |
| 3 | (Separate call) Tap "decline".                                                                            | Call ends with "Missed call: declined" log entry (or carrier equivalent).        |    |
| 4 | (Separate call) Don't answer; let it ring out.                                                            | Call surfaces as "missed" in the log.                                          |      |
| 5 | (Separate call) Answer, then have the other party hang up.                                                | InCallActivity dismisses cleanly within 1 sec.                                 |      |

## D. in-call control round-trip

While on an active call:

| # | step                                                          | expected                                                                                  | pass |
|---|---------------------------------------------------------------|-------------------------------------------------------------------------------------------|------|
| 1 | Tap "mute".                                                   | Verb flips to "unmute". Other party confirms they cannot hear you.                        |      |
| 2 | Tap "unmute".                                                 | Verb flips to "mute". Audio resumes.                                                      |      |
| 3 | Tap "speaker".                                                | Verb flips to "earpiece". Audio routes to phone speaker.                                  |      |
| 4 | Tap "earpiece".                                               | Verb flips to "speaker". Audio routes back to ear.                                        |      |
| 5 | Tap "keypad". Tap each of `1 2 3 4 5 6 7 8 9 * 0 #`.          | Each press emits a DTMF tone the other party hears. "back" returns to active footer.       |      |
| 6 | Tap "hang up".                                                | Activity dismisses. Recents shows correct duration.                                       |      |

## E. Bluetooth audio routing

Pair an AirPods Pro AND a generic Sony headset (or any non-Apple BT headset)
ahead of time.

| # | step                                                                                            | expected                                                                                 | pass |
|---|-------------------------------------------------------------------------------------------------|------------------------------------------------------------------------------------------|------|
| 1 | Place an outbound call with no headset connected.                                                | "speaker" toggles between earpiece and speaker.                                          |      |
| 2 | Mid-call, connect the AirPods Pro.                                                              | Audio routes to AirPods automatically. Speaker verb behavior reflects the new routing.   |      |
| 3 | Mid-call, switch to the Sony headset (disconnect AirPods or use the OS audio chooser).         | Audio follows. No silence longer than 1-2 sec.                                          |      |
| 4 | Mid-call, disconnect both headsets.                                                             | Audio falls back to earpiece (or whichever route was selected before the headset).      |      |
| 5 | Pair AirPods, place call, answer using the AirPods stem squeeze / Sony button.                 | Call answers from the headset. End from headset works too.                              |      |

(0.5 → 1.0 task: the in-call screen still only exposes earpiece/speaker
verbs. Bluetooth routing comes from the OS chooser; we may add a route
verb cycle in 1.0 if the gauntlet shows users want it.)

## F. car Bluetooth (handsfree profile)

| # | step                                                                                              | expected                                                          | pass |
|---|---------------------------------------------------------------------------------------------------|-------------------------------------------------------------------|------|
| 1 | Pair your phone to a car's handsfree profile. Have someone call you.                              | Incoming-call announcement plays in the car.                      |      |
| 2 | Press the car's accept button.                                                                    | Call answers in the car. Voice both directions.                   |      |
| 3 | Press the car's decline / hang-up button.                                                         | Call ends.                                                        |      |
| 4 | While in-call, switch source on the car (BT call → phone speaker via car UI).                    | Audio follows the car's routing decision.                         |      |

## G. screening — block list

| # | step                                                                                          | expected                                                                                              | pass |
|---|-----------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------|------|
| 1 | Add a number to the block list (settings → blocked numbers).                                  | Number persists in `filesDir/blocked.json`.                                                           |      |
| 2 | Have the blocked number call you.                                                             | Phone does NOT ring. No notification. Call appears in recents as "blocked".                           |      |
| 3 | Add the same number through the recents long-press → "block" action.                          | Number lands in block list (no duplicate).                                                            |      |
| 4 | Remove the block via long-press in the block list editor. Re-call.                            | Phone rings normally.                                                                                 |      |

## H. screening — rules

| # | step                                                                                                          | expected                                                                                                              | pass |
|---|---------------------------------------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------|------|
| 1 | Settings → screening rules. Add `^1?800` action `silence`.                                                    | Rule persists in `screening-rules.json`.                                                                              |      |
| 2 | Have an 800 number call you.                                                                                  | Android 10+: phone surface appears, ringer is muted (you may see vibration if enabled). Android 8/9: call is blocked without reject and remains visible in log/notification. |      |
| 3 | Change the action to `reject` (long-press to remove + re-add, or tap the action toggle).                      | Rule persists with new action.                                                                                        |      |
| 4 | Re-call.                                                                                                      | Phone does NOT ring. Logs as "blocked".                                                                               |      |
| 5 | Add a rule with a deliberately bad regex (`(unclosed`).                                                       | Rule persists; bad regex silently doesn't match (caught at evaluation time). Other rules continue to work.            |      |
| 6 | Use the SAF importer with a plaintext file containing a comment (`# foo`), a blank line, and two valid rules. | Toast says "imported 2 rules". Rules appear in the editor. Re-importing the same file does not duplicate them.        |      |

**Critical**: "screening doesn't swallow legitimate calls." Ring yourself
from a number that should NOT match any rule. If the call is rejected or
silenced, that's a 1.0 blocker.

## I. multi-SIM picker

Requires a device with two active call-capable subscriptions.

| # | step                                                                              | expected                                                                                          | pass |
|---|-----------------------------------------------------------------------------------|---------------------------------------------------------------------------------------------------|------|
| 1 | Type a number, tap "call".                                                        | StillActionSheet appears with one row per SIM (e.g. "sim 1 — verizon", "sim 2 — t-mobile").       |      |
| 2 | Pick SIM 1.                                                                       | Call routes via SIM 1. Recents row should show the call originated from SIM 1.                    |      |
| 3 | Place another call, pick SIM 2.                                                   | Routes via SIM 2.                                                                                 |      |
| 4 | Disable one SIM in system settings, return to the app, place a call.              | No picker appears (single-SIM bypass kicks in).                                                   |      |

## J. voicemail count

Requires a carrier that pushes MWI notifications.

| # | step                                                                                                  | expected                                                                                          | pass |
|---|-------------------------------------------------------------------------------------------------------|---------------------------------------------------------------------------------------------------|------|
| 1 | Have someone leave you a voicemail (or use carrier test number).                                      | Within ~30 sec, dial pad shows "voicemail / 1 new" row above the keypad.                          |      |
| 2 | Tap the voicemail row.                                                                                | Carrier voicemail intent fires (`*86` or carrier-specific number).                                |      |
| 3 | Listen to + delete the voicemail.                                                                     | After re-opening the app, the row disappears (count back to 0).                                   |      |
| 4 | Hardened build only (GrapheneOS): if the row never appears, check logcat for hidden-API blocks.       | Reflection failure should be silent; the row simply hides — no crash.                             |      |

## K. permission denial recovery

For each runtime permission, deny it once and verify graceful degradation:

| permission           | denial behavior                                                                              | pass |
|----------------------|----------------------------------------------------------------------------------------------|------|
| `READ_CALL_LOG`      | Recents shows empty state. Granting later re-subscribes the observer (no app restart).        |      |
| `READ_CONTACTS`      | Names in recents collapse to raw numbers. Contact search returns no results, no crash.        |      |
| `READ_PHONE_STATE`   | Multi-SIM picker never appears. Voicemail row stays hidden.                                   |      |
| `POST_NOTIFICATIONS` | No incoming-call full-screen surface (system blocks it). Fall back to dial pad activity.       |      |
| `CALL_PHONE`         | Tap "call" → falls back to `ACTION_DIAL` so the number isn't lost.                            |      |

## L. CSV export

| # | step                                                                                                  | expected                                                                                                  | pass |
|---|-------------------------------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------|------|
| 1 | Settings → export call log. SAF picker opens with default name `still-dialer-YYYY-MM-DD.csv`.         | Default name matches today's date.                                                                        |      |
| 2 | Save to Downloads. Open the file in a spreadsheet.                                                    | Header row present. Each row has `timestamp,direction,number,name,duration_sec`. Names with commas quoted.|      |
| 3 | Re-export overwriting the same file.                                                                  | Toast "exported N rows". File timestamp updates.                                                          |      |
| 4 | Deny write to a read-only SAF location.                                                               | Toast "export failed" surfaces. No silent corruption.                                                     |      |

---

## reporting a failure

If a row fails on a real device, capture:
- device + OS + build number
- carrier (and APN if relevant)
- exact step that failed
- relevant `adb logcat -d` output (filter `dev.chuds.stilldialer` plus `Telecom`)
- screenshot of the surface at the moment of failure

File as a GitHub issue with label `gauntlet-1.0`.
