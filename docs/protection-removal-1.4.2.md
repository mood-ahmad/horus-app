# 1.4.2: the protection-removal request, and the approval that had no way back

He reported that removal requests are sent and never arrive. The request does arrive: the relay has
five of them from 04:19 to 04:22. What never arrived was the approval, because no build could receive
one. This is the whole path, what was missing at each hop, and what this build changes.

## The path as it stood

1. Creation. `ui/fragments/main/reducers/ReducersFragment.kt:178-209` makes a request id with
   `ProtectionRemoval.newRequest()` (`remotecontrol/ProtectionRemoval.kt:144-149`, stored in the
   `protection_removal` preferences) and builds the two lines a signed approval has to echo.
2. Addressing. The device id is `RelayCredentials.deviceId()`, derived from the Android ID
   (`ProtectionRemoval.kt:139`), the same id the heartbeat sends, so one phone has one id.
3. Transport. `RemovalRequestRelay.send()` posts `{deviceId, requestId}` to
   `/api/device/removal-request` with the compiled device key (`RemovalRequestRelay.kt:16-26`). This
   works: the deployed relay records a `removal` event for each one, and the console lists it.
4. Receipt. There was none. On success the screen showed a toast and nothing else
   (`ReducersFragment.kt`, the `Result.Sent` branch), so the person sending had no values to hand over
   even by chat. On the owner's side the console lists the request as an event line and has no approve
   action. On the device side the only approval intake was `EmailCommandReceiver`, and the release
   workflow passes no mail credentials, so `isConfigured()` is false (`EmailCommandReceiver.kt:124-128`,
   `build.gradle.kts:32-43`) and that receiver never starts.
5. Return. Even if an approval existed, nothing could carry it back. The heartbeat reply is the only
   inbound channel a release build has, and it was parsed for `commands` and returned immediately
   (`RelayHeartbeat.kt:382-383`), so nothing else in the reply was ever read.

So: the request goes out, the approval cannot come back, and nothing on the sending side gave the
person anything to act on. Three separate gaps, one visible symptom.

## What this build changes

- `remotecontrol/ProtectionRemoval.kt`: one shared `consume(context, body)` - verify with the existing
  RSA verifier, and on VALID clear the pending request and lift the protection exactly as the mail path
  did. One verifier, one apply step, every intake. `approvalText()` turns the four fields a relay reply
  carries into the body that verifier already reads.
- `remotecontrol/RelayHeartbeat.kt`: the heartbeat reply is now read for an `approval` object as well as
  for commands, and it no longer returns before looking. This is the real path: the approval arrives on
  the next heartbeat, about thirty seconds, and the protection lifts with nothing for him to paste.
- `remotecontrol/EmailCommandReceiver.kt`: its own copy of verify-and-apply is replaced by `consume`, so
  a fix to one path is a fix to all of them.
- `ui/fragments/main/reducers/ReducersFragment.kt`: a successful send now shows the device and request
  values with the copy button, not only a failed one, and the same dialog takes an approval back and
  verifies it. That is the manual way in, and it is the fallback, not the fix.
- Strings for the new dialog in all eleven locales, added at the end of each file.

## The contract the relay has to meet

The device reads, in the heartbeat reply:

    "approval": { "deviceId": "...", "requestId": "...", "expiresAt": 1765..., "signature": "base64" }

`signature` is SHA256withRSA over `CURBOX-UNLOCK-V1|deviceId|requestId|expiresAtSec`, base64, the same
canonical string the app has always used. The device ignores the object when it is absent, so the app
change is inert until the Worker sends one. Nothing else in the reply changes.

## What is proven, and what is not

- PROVEN, by the deployed relay's own records: the request reaches the server, five times tonight, with
  no transport fault. The blank reason, network type and URLs on those rows are not a fault: the app
  sends only `deviceId` and `requestId` (`RemovalRequestRelay.kt:22-25`) and the console prints those
  other fields only for the event kinds that carry them.
- PROVEN, from the deployed console page: it has no approve action. Its only write calls are login, a
  START or STOP command, and forget.
- PROVEN, by unit test: the verifier accepts a correctly signed approval and rejects a wrong device, a
  wrong request, an expired one and a tampered one, and the four relay fields now round-trip into the
  body it reads (`ProtectionRemovalTest.theRelayFieldsBecomeTheTextTheParserReads`).
- NOT PROVEN: that an approval reaches a phone over the relay, because the Worker does not send one yet.
  The app side of that path is written and inert.
- NOT PROVEN: who holds the private key. The app carries only the public key. Until something can sign,
  no approval can exist, and neither the automatic path nor the paste path can succeed. That decision is
  the owner's, not this build's.
