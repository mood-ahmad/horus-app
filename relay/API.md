# Horus relay API contract (for the app side)

Base URL: the deployed worker, e.g. https://horus-relay.<account>.workers.dev (set by the owner later).
Phone auth on every /api/device/* call: header `Authorization: Bearer <DEVICE_KEY>` (shared secret, same on all phones; store in app config, not in source).
All bodies and replies are JSON.

## POST /api/device/heartbeat  (every 30 s, also while the engine is stopped)
Request:
{ "id": "<stable device id, max 64>", "name": "Samsung SM-A528B",
  "version": "1.2.171", "engine": "running" | "stopped" | "starting" | "stopping",
  "localUrl": "http://192.168.x.x:PORT/..." | null,
  "publicUrl": "https://xxxx.trycloudflare.com/..." | null,
  "loc": { "lat": 30.59, "lon": 31.50, "acc": 25, "at": <ms of the fix> } }   // optional; omit when there is no fresh fix
Send the current links every time; the page updates automatically when they change.
Reply: { "ok": true, "now": <ms>, "commands": [ { "id": "<commandId>", "type": "START" | "STOP" } ] }
`commands` has at most one entry. It repeats on every heartbeat until acked or 10 min old.

## POST /api/device/ack
{ "id": "<device id>", "commandId": "<from heartbeat>", "ok": true|false, "note": "short text" }
Send after the command finished (or failed). Do not run the same commandId twice.

## App behavior required
- Heartbeat loop runs in the app process (not the engine), so it keeps running after STOP and can run START.
- STOP = stop the engine fully (same as existing stop). START = same as existing start. Existing email commands stay unchanged.
- Send a heartbeat right after any engine state change.
- Device id: stable per install (e.g. ANDROID_ID hash or stored random UUID).

## Login guard
POST /api/login counts failed attempts in one Durable Object (`Auth`), so a fresh connection, an
extra header or a new address cannot reset the count.

- 5 wrong passwords from one address inside 15 minutes locks that address for 15 minutes.
- While locked, `/api/login` answers `429` with `{ error: "locked", retryAfterSec }`, and the correct
  password is refused too, so the lock is not a hint that a guess was right.
- A successful login clears that address's counter.
- An unset PAGE_PASSWORD matches nothing.

## Login record
Every login attempt is written to the same object, newest last. Nothing else is recorded: no
commands, no live opens, no location reads, no user agent, no device ids.
The newest 2000 rows are kept; older rows are pruned as new ones arrive.

Events: `login-ok`, `login-bad`, `login-locked`. A row is the time, the event and the source
address, and nothing else; the object refuses any other event.

GET /api/audit?limit=200  (session token) -> { entries: [ { t, ev, ip } ] }
Newest first, capped at 500 per call.

The login limit is per source address: five wrong passwords from one address inside fifteen minutes
locks that address for fifteen minutes, and one row records the lock. There is no global lock on
purpose - a stranger guessing wrong must not be able to lock the owner out of his own console. The
cost, written down because it is the trade: an address that rotates can keep guessing, slowed only by
the per-address lock and the 400ms delay on every wrong password.

How to read it: the Devices page has an Activity button that lists it. Or, with a session token:
curl -H "Authorization: Bearer <token>" https://<worker>/api/audit?limit=200

## Page API (session token from POST /api/login {password})
GET /api/devices -> { now, devices:[{id,name,version,engine,online,lastSeen,localUrl,publicUrl,pending,lastResult,loc}] }  // loc = last reported {lat,lon,acc,at} or null; the page shows it on a map
POST /api/devices/:id/command {type:"START"|"STOP"}
DELETE /api/devices/:id (forget device; not exposed in UI yet)
A device is "online" if its last heartbeat was under 90 s ago.

## Removal requests (session token)
GET /api/removals -> { requests:[{ id, deviceId, deviceName, at, state, expiresAt? }] }
Every protection-removal request the relay still remembers, newest first (capped at 200), merged with
the console's own decision for each one. `state` is `pending`, `approved` or `declined`.

POST /api/removal/approve { requestId }  -> signs the removal for the phone
POST /api/removal/cancel  { requestId }  -> declines it for good

One row per device: the newest request for that device is the row, and the ids it replaced are that
row's `history`, kept on the relay but never a row of their own. A declined request is not listed at all,
so Cancel makes the row leave the page while the decision stays stored and an approve of it is refused.

A row is `superseded` when a newer request from the same device exists. The phone keeps one pending
request at a time, so an older one can never pass its own check (it answers WRONG_REQUEST) and the
relay refuses an approve on it with 409 rather than signing something the phone will reject. Cancel
stays available on a superseded request while it is still pending.

Cancel has no counterpart in the phone's protocol, so what it does is defined here: the relay stores
`state: "declined"` for that request, clears the stored `approval` if it was that request, and sends
the phone nothing. No signature exists, so the phone cannot act on the request; a later approve of the
same request is refused with 409 and nothing is signed. Approving a request that was already declined
is refused the same way. The device keeps its protection throughout.

## Deleting and retention (session token)
POST /api/events/delete {seq}|{seqs}   -> deletes one event row, or every ticked one
POST /api/removals/delete {deviceIds}  -> deletes those rows and the request history behind them
POST /api/events/prune  {days}         -> deletes events older than days (7/14/30 in the console)
POST /api/removals/delete {requestId}  -> deletes one decided request (409 while it is pending)
POST /api/removals/prune  {days}       -> deletes decided requests older than days

Retention: the relay prunes device events and decided removal requests older than 14 days by itself, at
most once an hour, on the heartbeat. A pending request is never pruned, and deleting a decided request
also removes the event row that carried it so it cannot come back as a fresh pending row.

## Deploy (needs the owner's Cloudflare account, free plan)
npm i -g wrangler; wrangler login (or CLOUDFLARE_API_TOKEN);
wrangler secret put PAGE_PASSWORD; wrangler secret put DEVICE_KEY; wrangler secret put SESSION_SECRET;
wrangler deploy    # this also creates the Auth object (migration v2); no new secret is needed
Free tier: Durable Object SQLite is on the free plan. The free plan allows 100,000 Durable Object
requests a day, 100,000 rows written a day and 5 GB of storage. 30 s heartbeats are about 2,900
writes per device per day; the login guard and the audit log add a handful of writes per action and
the log is capped at 2000 rows, so one person's use stays far inside the free allowance.

## The console's own view of a request (why a list can look empty)

A decision the console makes is stored as JSON text under `rd:<requestId>` and the list merges those
decisions into the rows it builds from the event log. That read used to treat the stored text as an
object, so no decision was ever merged: every request rendered as pending with `decidedAt: 0`, a cancel
answered 200 and changed nothing visible, and a reload put the row back. The read now parses the stored
text and skips a value it cannot parse instead of dropping the whole map.

The Alerts feed is a chronological log for alerts, ready notices and links. A removal request shows
there once per phone, the newest one; a cancelled request is not shown there at all. The Removals tab
shows a cancelled request as DECLINED with no approve or cancel action, so a decision never blanks the
page, and `GET /api/removals` reports `count` (rows held) and `hidden` (cancelled ones) beside the rows.
A read that fails answers 500 with the reason rather than an empty 200.

Pruning normalises timestamps: older builds wrote seconds, newer ones milliseconds, and a seconds value
read as milliseconds looks like 1970. `normTs` accepts both and returns 0 for anything it cannot read,
and every prune skips a row whose timestamp it cannot read rather than deleting it.

The Removals tab shows only open requests. When nothing is open it says so and names how many decided
requests the relay still holds, with a link to a decided view (`#removals/decided`) where a decided
request shows as APPROVED or DECLINED and can only be deleted. The Alerts feed never goes blank without
saying why. `GET /api/removals` therefore answers `requests` (open), `decided` (held decisions), `count`
(all held) and `hidden` (decided), so the console can say what it is not showing.
