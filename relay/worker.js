// Horus relay: central Devices page + API. Free Cloudflare Workers + Durable Object.
// Phones: Authorization: Bearer <DEVICE_KEY>. Page: Authorization: Bearer <session token>.
const DEFAULT_ONLINE_MS = 90_000;
const CMD_TTL_MS = 10 * 60_000;
const SESSION_MS = 30 * 24 * 3600_000;
const enc = new TextEncoder();

// Login guard and audit log. Both live in one Durable Object because that is the only place on
// Workers with a strongly consistent counter: KV is eventually consistent and the Cache API is
// per-colo and evictable, so either one lets a burst of attempts slip through, and a fresh
// connection or an extra header cannot reset a number that a single object owns.
const LOGIN_WINDOW_MS = 15 * 60_000;
const LOGIN_MAX_FAILS = 5;      // wrong passwords from one address inside one window
const LOGIN_LOCK_MS = 15 * 60_000;
const GLOBAL_MAX_FAILS = 50;    // across every address, so rotating addresses does not help
const GLOBAL_LOCK_MS = 10 * 60_000;
const LOGIN_DELAY_MS = 400;     // the delay the login already had, kept on every wrong password
const AUDIT_KEEP = 2000;        // newest rows kept; older ones are pruned as new ones arrive
const LOCATION_LOG_GAP_MS = 60_000; // the location endpoint can repeat; one row a minute is enough

function authStub(env) {
  return env.AUTH.get(env.AUTH.idFromName("auth"));
}

// Fire and forget: the audit row must never slow down or fail the request it describes.
function audit(env, ctx, ev, detail = {}) {
  try {
    ctx.waitUntil(
      authStub(env)
        .fetch("https://auth/log", { method: "POST", body: JSON.stringify({ ev, ...detail }) })
        .catch(() => {})
    );
  } catch (_) {}
}

const json = (o, s = 200) =>
  new Response(JSON.stringify(o), {
    status: s,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });

async function hmac(secret, msg) {
  const k = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("HMAC", k, enc.encode(msg));
  return [...new Uint8Array(sig)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function safeEq(a, b) {
  if (a.length !== b.length) return false;
  let r = 0;
  for (let i = 0; i < a.length; i++) r |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return r === 0;
}

const bearer = (req) => (req.headers.get("authorization") || "").replace(/^Bearer\s+/i, "");

async function sessionOk(req, env) {
  const t = bearer(req).split(".");
  if (t.length !== 2 || !(Number(t[0]) > Date.now())) return false;
  return safeEq(await hmac(env.SESSION_SECRET, "s" + t[0]), t[1]);
}

export default {
  async fetch(req, env, ctx) {
    const url = new URL(req.url);
    const p = url.pathname;
    if (!p.startsWith("/api/")) return env.ASSETS.fetch(req);

    if (p === "/api/status" && req.method === "GET") {
      const h = env.HUB.get(env.HUB.idFromName("main"));
      return h.fetch("https://hub/status", { method: "GET" });
    }

    // Maintenance diagnostics: private, needs the separate DIAG_KEY secret.
    if (p === "/api/diag" && req.method === "GET") {
      if (!env.DIAG_KEY || !safeEq(bearer(req), env.DIAG_KEY)) return json({ error: "unauthorized" }, 401);
      const h = env.HUB.get(env.HUB.idFromName("main"));
      return h.fetch("https://hub/diag", { method: "GET" });
    }

    // Location for the console page served by the phone. It is only returned to a
    // holder of the phone's own random location key (never listed anywhere).
    if (p === "/api/console-loc") {
      const cors = { "access-control-allow-origin": "*", "access-control-allow-methods": "GET", "cache-control": "no-store" };
      if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: cors });
      if (req.method !== "GET") return json({ error: "not found" }, 405);
      const k = new URL(req.url).searchParams.get("k") || "";
      audit(env, ctx, "location-read", { ip: req.headers.get("cf-connecting-ip") || "unknown" });
      const h = env.HUB.get(env.HUB.idFromName("main"));
      const r = await h.fetch("https://hub/console-loc", { method: "POST", body: JSON.stringify({ k }) });
      return new Response(await r.text(), { status: r.status, headers: { "content-type": "application/json", ...cors } });
    }

    // The password is checked and the attempt counted inside the Auth object, so the count cannot be
    // skipped by a header, a new connection or a different address.
    if (p === "/api/login" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      const r = await authStub(env).fetch("https://auth/login", {
        method: "POST",
        body: JSON.stringify({
          password: typeof b.password === "string" ? b.password : "",
          ip: req.headers.get("cf-connecting-ip") || "unknown",
          ua: (req.headers.get("user-agent") || "").slice(0, 200),
        }),
      });
      const out = await r.json().catch(() => ({}));
      if (out.locked) return json({ error: "locked", retryAfterSec: out.retryAfterSec || 60 }, 429);
      if (!out.ok) return json({ error: "bad password" }, 401);
      const exp = String(Date.now() + SESSION_MS);
      return json({ token: exp + "." + (await hmac(env.SESSION_SECRET, "s" + exp)) });
    }

    const hub = env.HUB.get(env.HUB.idFromName("main"));
    const forward = (path, init) => hub.fetch("https://hub" + path, init);

    if (p.startsWith("/api/device/")) {
      if (!safeEq(bearer(req), env.DEVICE_KEY || "")) {
        audit(env, ctx, "device-auth-fail", { ip: req.headers.get("cf-connecting-ip") || "unknown" });
        return json({ error: "unauthorized" }, 401);
      }
      return forward(p.replace("/api/device", ""), { method: req.method, body: req.method === "POST" ? await req.text() : undefined });
    }

    if (!(await sessionOk(req, env))) return json({ error: "unauthorized" }, 401);

    // What he signed in and what he then did. Newest first, capped, session-protected.
    if (p === "/api/audit" && req.method === "GET") {
      const limit = Math.min(Math.max(Number(url.searchParams.get("limit")) || 100, 1), 500);
      const r = await authStub(env).fetch("https://auth/audit?limit=" + limit, { method: "GET" });
      return json(await r.json());
    }

    if (p === "/api/devices" && req.method === "GET") return forward("/list", { method: "GET" });
    if (p === "/api/live" && req.method === "GET") {
      audit(env, ctx, "live-open", { ip: req.headers.get("cf-connecting-ip") || "unknown" });
      return forward("/live", { method: "GET" });
    }
    const m = p.match(/^\/api\/devices\/([^/]+)\/command$/);
    if (m && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      const id = decodeURIComponent(m[1]);
      audit(env, ctx, "command", {
        device: id,
        detail: String(b.type || ""),
        ip: req.headers.get("cf-connecting-ip") || "unknown",
      });
      return forward("/command", { method: "POST", body: JSON.stringify({ id, type: b.type }) });
    }
    const d = p.match(/^\/api\/devices\/([^/]+)$/);
    if (d && req.method === "DELETE") return forward("/forget", { method: "POST", body: JSON.stringify({ id: decodeURIComponent(d[1]) }) });
    return json({ error: "not found" }, 404);
  },
};

// Hub = the coordinator. One Durable Object, free plan.
// Leadership: exactly one device is "leader" (the phone that carries the live server).
// The leader is alive while its own heartbeat is fresh (no separate lease writes).
// Only this object grants leadership, so two leaders cannot exist. Each change bumps `epoch`.
const FAIL_LIMIT = 3; // failed START acks before a device is rested
const REST_MS = 10 * 60_000;

// Location sent by the phone: { lat, lon, acc (m, -1 unknown), at (ms) }. Anything malformed is dropped.
function cleanDiag(g) {
  if (!g || typeof g !== "object") return null;
  const t = (v) => String(v == null ? "" : v).replace(/[^\x20-\x7e]/g, " ").slice(0, 200);
  return { extras: String(g.extras == null ? "" : g.extras).replace(/[^\x20-\x7e]/g, " ").slice(0, 700), engine: t(g.engine), location: t(g.location) };
}

function cleanLoc(l, now) {
  if (!l || typeof l !== "object") return null;
  const lat = Number(l.lat), lon = Number(l.lon), acc = Number(l.acc), at = Number(l.at);
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return null;
  return {
    lat: Math.round(lat * 1e6) / 1e6,
    lon: Math.round(lon * 1e6) / 1e6,
    acc: Number.isFinite(acc) ? Math.round(acc) : -1,
    at: Number.isFinite(at) && at > 0 && at <= now + 60000 ? at : now,
  };
}

export class Hub {
  constructor(state, env) {
    this.s = state.storage;
    this.online_ms = Number(env.ONLINE_MS) > 0 ? Number(env.ONLINE_MS) : DEFAULT_ONLINE_MS;
  }

  async load() {
    this.devs = new Map();
    for (const [k, v] of await this.s.list({ prefix: "d:" })) this.devs.set(k.slice(2), v);
    this.lead = (await this.s.get("lead")) || { id: null, epoch: 0, since: 0 };
    this.fo = (await this.s.get("failover")) || null;
    this.dirtyLead = false;
    this.dirty = new Set();
  }
  isOn(d, now) {
    return !!d && now - d.lastSeen < this.online_ms;
  }
  eligible(d, now) {
    return this.isOn(d, now) && !d.paused && !(d.restUntil && d.restUntil > now);
  }
  queueStart(d, now) {
    if (d.cmd && now - d.cmd.at < CMD_TTL_MS) return;
    d.cmd = { id: crypto.randomUUID(), type: "START", at: now, epoch: this.lead.epoch };
    this.dirty.add(d.id);
  }
  // Decide who leads. Called on every heartbeat, command, list and live request.
  elect(now) {
    const cur = this.devs.get(this.lead.id);
    if (this.lead.id && this.eligible(cur, now)) {
      // keep the leader running
      if (cur.engine === "stopped") this.queueStart(cur, now);
      return;
    }
    const rank = (d) => (d.engine === "running" ? 0 : d.engine === "starting" ? 1 : 2);
    const cands = [...this.devs.values()].filter((d) => this.eligible(d, now)).sort((a, b) => rank(a) - rank(b) || (a.id < b.id ? -1 : 1));
    const from = this.lead.id;
    if (!cands.length) {
      if (from) {
        this.lead = { id: null, epoch: this.lead.epoch, since: now };
        this.fo = { at: now, from, to: null, reason: "no device available" };
        this.dirtyLead = true;
      }
      return;
    }
    const w = cands[0];
    if (w.id === from) return;
    this.lead = { id: w.id, epoch: this.lead.epoch + 1, since: now };
    this.fo = { at: now, from: from || null, to: w.id, reason: !from ? "first leader" : cur ? "leader unavailable" : "leader gone" };
    this.dirtyLead = true;
    if (w.engine !== "running" && w.engine !== "starting") this.queueStart(w, now);
  }
  async flush() {
    for (const id of this.dirty) {
      const d = this.devs.get(id);
      if (d) await this.s.put("d:" + id, d);
    }
    if (this.dirtyLead) {
      await this.s.put("lead", this.lead);
      await this.s.put("failover", this.fo);
    }
  }
  roleOf(id) {
    return this.lead.id === id ? "leader" : "spare";
  }
  view(d, now) {
    return {
      id: d.id,
      name: d.name,
      version: d.version,
      engine: d.engine,
      online: this.isOn(d, now),
      role: this.lead.id === d.id ? "leader" : "spare",
      paused: !!d.paused,
      lastSeen: d.lastSeen,
      localUrl: d.localUrl,
      publicUrl: d.publicUrl,
      pending: d.cmd && now - d.cmd.at < CMD_TTL_MS ? d.cmd.type : null,
      lastResult: d.lastResult,
      loc: d.loc || null,
    };
  }

  async fetch(req) {
    const p = new URL(req.url).pathname;
    const body = req.method === "POST" ? await req.json().catch(() => ({})) : {};
    const now = Date.now();
    await this.load();

    if (p === "/heartbeat") {
      const id = String(body.id || "").slice(0, 64);
      if (!id) return json({ error: "id required" }, 400);
      const prev = this.devs.get(id) || {};
      const engine = ["running", "stopped", "starting", "stopping"].includes(body.engine) ? body.engine : "unknown";
      const dev = {
        id,
        name: String(body.name || id).slice(0, 80),
        version: String(body.version || "").slice(0, 32),
        engine,
        localUrl: body.localUrl ? String(body.localUrl).slice(0, 300) : null,
        publicUrl: body.publicUrl ? String(body.publicUrl).slice(0, 300) : null,
        lastResult: prev.lastResult || null,
        locKey: /^[A-Za-z0-9]{16,64}$/.test(String(body.locKey || "")) ? String(body.locKey) : prev.locKey || null,
        lastSeen: now,
        cmd: prev.cmd && now - prev.cmd.at < CMD_TTL_MS ? prev.cmd : null,
        // A manual STOP rests the phone. It is cleared when the phone is started again
        // (by page START, locally, or by the app restarting after being offline).
        paused: !!prev.paused && this.isOn(prev, now) && !(engine === "running" && !(prev.cmd && prev.cmd.type === "STOP")),
        fails: engine === "running" ? 0 : prev.fails || 0,
        restUntil: prev.restUntil || 0,
        loc: cleanLoc(body.loc, now) || prev.loc || null,
        diag: cleanDiag(body.diag) || prev.diag || null,
      };
      this.devs.set(id, dev);
      this.dirty.add(id);
      // A reinstall can register the same phone under a new id. Drop older
      // entries with the same name that have been offline for 5+ minutes;
      // a phone that is really still around simply re-registers on its next heartbeat.
      for (const [oid, od] of [...this.devs]) {
        if (oid !== id && od.name === dev.name && now - od.lastSeen > 5 * 60_000) {
          await this.s.delete("d:" + oid);
          this.devs.delete(oid);
          this.dirty.delete(oid);
        }
      }
      this.elect(now);
      await this.flush();
      const c = dev.cmd;
      return json({
        ok: true,
        now,
        role: this.roleOf(id),
        epoch: this.lead.epoch,
        leaderId: this.lead.id,
        commands: c ? [{ id: c.id, type: c.type, epoch: c.epoch ?? this.lead.epoch }] : [],
      });
    }

    if (p === "/ack") {
      const id = String(body.id || "");
      const dev = this.devs.get(id);
      if (!dev) return json({ error: "unknown device" }, 404);
      if (dev.cmd && dev.cmd.id === body.commandId) {
        dev.lastResult = { type: dev.cmd.type, ok: !!body.ok, note: String(body.note || "").slice(0, 200), at: now };
        if (dev.cmd.type === "START") {
          dev.fails = body.ok ? 0 : (dev.fails || 0) + 1;
          if (dev.fails >= FAIL_LIMIT) {
            dev.restUntil = now + REST_MS; // stop retrying a phone that cannot start
            dev.fails = 0;
          }
        }
        dev.cmd = null;
        this.dirty.add(id);
        this.elect(now);
        await this.flush();
      }
      return json({ ok: true });
    }

    if (p === "/command") {
      const dev = this.devs.get(body.id);
      if (!dev) return json({ error: "unknown device" }, 404);
      if (body.type !== "START" && body.type !== "STOP") return json({ error: "type must be START or STOP" }, 400);
      dev.cmd = { id: crypto.randomUUID(), type: body.type, at: now, epoch: this.lead.epoch };
      // A manual STOP rests the phone (never auto-started); a manual START brings it back.
      dev.paused = body.type === "STOP";
      if (body.type === "START") dev.restUntil = 0;
      this.dirty.add(dev.id);
      this.elect(now);
      await this.flush();
      return json({ ok: true, commandId: dev.cmd.id });
    }

    if (p === "/forget") {
      await this.s.delete("d:" + body.id);
      this.devs.delete(body.id);
      this.elect(now);
      await this.flush();
      return json({ ok: true });
    }

    if (p === "/status") {
      this.elect(now);
      await this.flush();
      const online = [...this.devs.values()].filter((d) => this.isOn(d, now)).length;
      const l = this.devs.get(this.lead.id);
      return json({ online, live: !!(l && this.isOn(l, now) && l.engine === "running" && l.publicUrl) });
    }

    if (p === "/console-loc") {
      const k = String(body.k || "");
      if (k.length < 16) return json({ error: "not found" }, 404);
      for (const d of this.devs.values()) {
        if (d.locKey && d.locKey === k && d.loc) return json({ lat: d.loc.lat, lon: d.loc.lon, acc: d.loc.acc, ts: d.loc.at });
      }
      return json({ error: "not found" }, 404);
    }

    if (p === "/diag") {
      const diag = [...this.devs.values()].map((d) => ({ name: d.name, version: d.version, online: this.isOn(d, now), seenAgoSec: Math.round((now - d.lastSeen) / 1000), diag: d.diag || null }));
      return json({ diag });
    }

    if (p === "/live") {
      this.elect(now);
      await this.flush();
      const online = [...this.devs.values()].filter((d) => this.isOn(d, now)).length;
      const l = this.devs.get(this.lead.id);
      if (!online) return json({ ok: false, reason: "offline", online }, 503);
      if (!l || !this.isOn(l, now)) return json({ ok: false, reason: "electing", online }, 503);
      if (l.engine !== "running" || !l.publicUrl) return json({ ok: false, reason: "starting", leader: l.name, online }, 503);
      return json({ ok: true, url: l.publicUrl, leader: l.name, epoch: this.lead.epoch, online });
    }

    if (p === "/list") {
      this.elect(now);
      await this.flush();
      const devices = [...this.devs.values()]
        .map((d) => this.view(d, now))
        .sort((a, b) => Number(b.role === "leader") - Number(a.role === "leader") || Number(b.online) - Number(a.online) || a.name.localeCompare(b.name));
      const l = this.devs.get(this.lead.id);
      return json({
        now,
        online: devices.filter((d) => d.online).length,
        leader: l ? { id: l.id, name: l.name, epoch: this.lead.epoch, since: this.lead.since } : null,
        failover: this.fo ? { ...this.fo, fromName: this.devs.get(this.fo.from)?.name || null, toName: this.devs.get(this.fo.to)?.name || null } : null,
        devices,
      });
    }
    return json({ error: "not found" }, 404);
  }
}

// Auth = the login guard and the audit log. One object, so one authoritative counter.
//
// The limit is two-sided on purpose: five wrong passwords from one address locks that address for
// fifteen minutes, and fifty wrong passwords from anywhere locks the login for ten minutes. The
// global lock means an attacker who rotates addresses cannot keep guessing, and it costs him a
// window where the login answers "try again later". That trade is deliberate: a locked-out minute is
// better than a password that can be guessed at full speed.
export class Auth {
  constructor(state, env) {
    this.s = state.storage;
    this.env = env;
  }

  async fetch(req) {
    const url = new URL(req.url);
    const p = url.pathname;
    const now = Date.now();
    const body = req.method === "POST" ? await req.json().catch(() => ({})) : {};

    if (p === "/login") return this.login(body, now);
    if (p === "/log") return this.append(body, now);
    if (p === "/audit") {
      const limit = Math.min(Math.max(Number(url.searchParams.get("limit")) || 100, 1), 500);
      const entries = [];
      for await (const [, v] of this.s.list({ prefix: "a:", limit, reverse: true })) entries.push(v);
      return json({ entries });
    }
    return json({ error: "not found" }, 404);
  }

  async login({ password, ip, ua }, now) {
    const ipKey = "f:" + String(ip || "unknown").slice(0, 64);
    const perIp = (await this.s.get(ipKey)) || { n: 0, since: now, until: 0, logged: false };
    const all = (await this.s.get("f:all")) || { n: 0, since: now, until: 0 };

    if (now - perIp.since > LOGIN_WINDOW_MS) { perIp.n = 0; perIp.since = now; }
    if (now - all.since > LOGIN_WINDOW_MS) { all.n = 0; all.since = now; }

    const lockedUntil = Math.max(perIp.until || 0, all.until || 0);
    if (lockedUntil > now) {
      // One row per address per lock, so an attacker cannot turn the log into a flood.
      if (!perIp.logged) {
        perIp.logged = true;
        await this.s.put(ipKey, perIp);
        await this.append({ ev: "login-locked", ip, ua }, now);
      }
      return json({ locked: true, retryAfterSec: Math.ceil((lockedUntil - now) / 1000) });
    }
    perIp.logged = false;

    const expected = this.env.PAGE_PASSWORD || "";
    const ok = typeof password === "string" && password.length > 0 && safeEq(password, expected);

    if (ok) {
      await this.s.delete(ipKey);
      if (all.n) { all.n = 0; await this.s.put("f:all", all); }
      await this.append({ ev: "login-ok", ip, ua }, now);
      return json({ ok: true });
    }

    perIp.n = (perIp.n || 0) + 1;
    all.n = (all.n || 0) + 1;
    if (perIp.n >= LOGIN_MAX_FAILS) { perIp.until = now + LOGIN_LOCK_MS; perIp.logged = false; }
    if (all.n >= GLOBAL_MAX_FAILS) { all.until = now + GLOBAL_LOCK_MS; }
    await this.s.put(ipKey, perIp);
    await this.s.put("f:all", all);
    await this.append({ ev: "login-bad", ip, ua }, now);
    const delay = Number(this.env.LOGIN_DELAY_MS);
    await new Promise((r) => setTimeout(r, Number.isFinite(delay) ? delay : LOGIN_DELAY_MS));
    return json({ ok: false });
  }

  async append(row, now) {
    const ev = String(row.ev || "").slice(0, 40);
    const ip = String(row.ip || "").slice(0, 64);

    // Reading location can repeat every few seconds while the console is open; one row a minute.
    if (ev === "location-read") {
      const k = "t:loc:" + ip;
      const last = (await this.s.get(k)) || 0;
      if (now - last < LOCATION_LOG_GAP_MS) return json({ ok: true, skipped: true });
      await this.s.put(k, now);
    }

    const seq = ((await this.s.get("seq")) || 0) + 1;
    const entry = {
      t: now,
      ev,
      ip,
      ua: String(row.ua || "").slice(0, 120),
      device: String(row.device || "").slice(0, 80),
      detail: String(row.detail || "").slice(0, 200),
    };
    await this.s.put("a:" + String(seq).padStart(10, "0"), entry);
    await this.s.put("seq", seq);
    if (seq % 50 === 0) await this.prune(seq);
    return json({ ok: true, seq });
  }

  // Keep the newest AUDIT_KEEP rows. Keys sort by their zero-padded sequence, so pruning is
  // arithmetic rather than a scan.
  async prune(seq) {
    const oldestKept = seq - AUDIT_KEEP;
    if (oldestKept <= 50) return;
    const keys = [];
    for (let i = Math.max(1, oldestKept - 100); i < oldestKept; i++) {
      keys.push("a:" + String(i).padStart(10, "0"));
    }
    if (keys.length) await this.s.delete(keys);
  }
}
