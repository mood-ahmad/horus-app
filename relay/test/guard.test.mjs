// Tests for the login guard and the audit log, run against the real Auth class from worker.js with a
// fake Durable Object storage. No Cloudflare account and no network needed: `node test/guard.test.mjs`
import assert from "node:assert/strict";
import fs from "node:fs";

const src = fs.readFileSync(new URL("../worker.js", import.meta.url), "utf8");
const mod = await import("data:text/javascript," + encodeURIComponent(src));

function fakeStorage() {
  const m = new Map();
  return {
    _m: m,
    async get(k) { return m.get(k); },
    async put(k, v) { m.set(k, v); },
    async delete(k) { for (const key of Array.isArray(k) ? k : [k]) m.delete(key); },
    list({ prefix = "", limit = 1000, reverse = false } = {}) {
      const keys = [...m.keys()].filter((k) => k.startsWith(prefix)).sort();
      if (reverse) keys.reverse();
      const out = new Map();
      for (const k of keys.slice(0, limit)) out.set(k, m.get(k));
      return out;
    },
  };
}

function makeAuth(env = {}) {
  const state = { storage: fakeStorage() };
  const auth = new mod.Auth(state, { PAGE_PASSWORD: "secret", LOGIN_DELAY_MS: "0", ...env });
  return auth;
}

let ipSeq = 0;
async function login(auth, password, ip = "10.0.0." + ++ipSeq) {
  const r = await auth.fetch(
    new Request("https://auth/login", {
      method: "POST",
      body: JSON.stringify({ password, ip }),
    })
  );
  return { status: r.status, body: await r.json() };
}

async function auditRows(auth, limit = 500) {
  const r = await auth.fetch(new Request("https://auth/audit?limit=" + limit));
  return (await r.json()).entries;
}

// 1. Five wrong passwords lock that address; the sixth is refused without checking the password.
{
  const auth = makeAuth();
  for (let i = 0; i < 5; i++) {
    const out = await login(auth, "wrong", "1.1.1.1");
    assert.equal(out.body.ok, false);
    assert.equal(out.body.locked, undefined, "not locked before the fifth failure");
  }
  const locked = await login(auth, "wrong", "1.1.1.1");
  assert.equal(locked.body.locked, true);
  assert.ok(locked.body.retryAfterSec > 0);
  // Even the right password is refused while locked.
  const rightWhileLocked = await login(auth, "secret", "1.1.1.1");
  assert.equal(rightWhileLocked.body.locked, true);
}

// 2. One address being locked does not lock another.
{
  const auth = makeAuth();
  for (let i = 0; i < 5; i++) await login(auth, "wrong", "2.2.2.2");
  const other = await login(auth, "secret", "3.3.3.3");
  assert.equal(other.body.ok, true);
}

// 3. A success clears that address's failures: four wrong, then right, then four more is not locked.
{
  const auth = makeAuth();
  for (let i = 0; i < 4; i++) await login(auth, "wrong", "4.4.4.4");
  assert.equal((await login(auth, "secret", "4.4.4.4")).body.ok, true);
  for (let i = 0; i < 4; i++) await login(auth, "wrong", "4.4.4.4");
  const stillOpen = await login(auth, "wrong", "4.4.4.4");
  assert.equal(stillOpen.body.locked, undefined);
}

// 4. There is no global cap, on purpose: other addresses failing never locks this one. The trade is
//    written down in worker.js - a stranger cannot lock the owner out, and a rotating attacker is
//    only slowed, address by address.
{
  const auth = makeAuth();
  for (let i = 0; i < 50; i++) await login(auth, "wrong", "5.5.5." + i);
  const fresh = await login(auth, "secret", "9.9.9.9");
  assert.equal(fresh.body.ok, true, "another address's failures must not lock this one");
}

// 5. An empty or missing password never matches, even if PAGE_PASSWORD were unset.
{
  const auth = makeAuth({ PAGE_PASSWORD: "" });
  assert.equal((await login(auth, "", "6.6.6.6")).body.ok, false);
  assert.equal((await login(auth, "x", "6.6.6.7")).body.ok, false);
}

// 6. The log records both outcomes, newest first, and does not record the password.
{
  const auth = makeAuth();
  await login(auth, "wrong", "7.7.7.7");
  await login(auth, "secret", "7.7.7.8");
  const rows = await auditRows(auth);
  assert.equal(rows.length, 2);
  assert.equal(rows[0].ev, "login-ok");
  assert.equal(rows[1].ev, "login-bad");
  assert.equal(rows[0].ip, "7.7.7.8");
  assert.ok(!JSON.stringify(rows).includes("secret"), "the password never reaches the log");
}

// 7. Only login events are kept. Anything else is refused at the object, so a future call site
//    cannot widen the record by accident.
{
  const auth = makeAuth();
  for (const ev of ["location-read", "live-open", "command", "device-auth-fail"]) {
    const r = await auth.fetch(new Request("https://auth/log", { method: "POST", body: JSON.stringify({ ev, ip: "8.8.8.8" }) }));
    assert.equal(r.status, 400, ev + " must be refused");
  }
  const rows = await auditRows(auth);
  assert.equal(rows.length, 0);
}

// 8. A login row carries the time, the event and the address, and nothing else.
{
  const auth = makeAuth();
  await auth.fetch(new Request("https://auth/log", { method: "POST", body: JSON.stringify({ ev: "login-ok", ip: "1.2.3.4", ua: "Mozilla/5.0", device: "phone-1", detail: "START" }) }));
  const [row] = await auditRows(auth);
  assert.deepEqual(Object.keys(row).sort(), ["ev", "ip", "t"]);
}

// 9. The log is capped: writing past the limit prunes the oldest rows.
{
  const auth = makeAuth();
  for (let i = 0; i < 2100; i++) {
    await auth.fetch(new Request("https://auth/log", { method: "POST", body: JSON.stringify({ ev: "login-bad", ip: "1.2.3.4" }) }));
  }
  const rows = await auditRows(auth, 500);
  assert.equal(rows.length, 500, "the newest page is full");
  const total = auth.s._m.size;
  assert.ok(total < 2200, "pruning keeps the object from growing without bound, got " + total + " keys");
}

console.log("guard tests: all passed");
