var __defProp = Object.defineProperty;
var __name = (target, value) => __defProp(target, "name", { value, configurable: true });

// worker.js
var DEFAULT_ONLINE_MS = 9e4;
var CMD_TTL_MS = 10 * 6e4;
var SESSION_MS = 30 * 24 * 36e5;
var enc = new TextEncoder();
var LOGIN_WINDOW_MS = 15 * 6e4;
var LOGIN_MAX_FAILS = 5;
var LOGIN_LOCK_MS = 15 * 6e4;
var LOGIN_DELAY_MS = 400;
var AUDIT_KEEP = 2e3;
var LOGIN_EVENTS = /* @__PURE__ */ new Set(["login-ok", "login-bad", "login-locked"]);
var EVENT_KEEP = 500;
// Retention: device events and decided removal requests are deleted after this many days.
// A pending removal request is never deleted by the retention rule.
var RETENTION_DAYS = 14;
// Timestamps reach the relay in milliseconds, but older builds wrote seconds. A prune that
// reads a seconds value as milliseconds sees a 1970 date and deletes the row, so every prune
// normalises first and refuses to prune on a value it cannot read.
function normTs(v) {
  const n = Number(v) || 0;
  if (n >= 1e12) return n;
  if (n >= 1e9) return n * 1000;
  return 0;
}
var EVENT_PATHS = /* @__PURE__ */ new Map([
  ["/removal-request", "removal"],
  ["/alert", "alert"],
  ["/ready", "ready"],
  ["/links", "links"]
]);
// Only the trusted device may register with the relay or have its requests acted on.
// Anything else is refused and parked as pending owner approval. The trusted id lives in
// storage so it can be changed from the page without touching this code; OWNER_DEVICE is
// only the first-run default.
// Two ids belong to his phone: the heartbeat/command id derived from the Android ID, and
// the per-install id the relay notifier uses for alert/ready/links/removal-request.
var OWNER_DEVICES = ["e0c69dd9601e4761a2ece8e2e44fa043", "bd0f3b4a-76fd-36a4-ba3a-a7f20c3dd8e4"];
var DEVICE_INPUT_PATHS = /* @__PURE__ */ new Set(["/heartbeat", "/ack", "/removal-request", "/alert", "/ready", "/links", "/report"]);
var REPORT_MAX = 262144;
var REPORT_CHUNK = 6e4;
var FOREIGN_PARK_MS = 36e5;
var ENROLL_KEEP_MS = 7 * 864e5;
function authStub(env) {
  return env.AUTH.get(env.AUTH.idFromName("auth"));
}
__name(authStub, "authStub");
var json = /* @__PURE__ */ __name((o, s = 200) => new Response(JSON.stringify(o), {
  status: s,
  headers: { "content-type": "application/json", "cache-control": "no-store" }
}), "json");
async function hmac(secret, msg) {
  const k = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("HMAC", k, enc.encode(msg));
  return [...new Uint8Array(sig)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
__name(hmac, "hmac");
function safeEq(a, b) {
  if (a.length !== b.length) return false;
  let r = 0;
  for (let i = 0; i < a.length; i++) r |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return r === 0;
}
__name(safeEq, "safeEq");
var bearer = /* @__PURE__ */ __name((req) => (req.headers.get("authorization") || "").replace(/^Bearer\s+/i, ""), "bearer");
async function sessionOk(req, env) {
  const t = bearer(req).split(".");
  if (t.length !== 2 || !(Number(t[0]) > Date.now())) return false;
  return safeEq(await hmac(env.SESSION_SECRET, "s" + t[0]), t[1]);
}
__name(sessionOk, "sessionOk");
// The control page. Served from here so a page change is a code change, one upload, one rollback.
var PAGE_HTML = "<!doctype html>\n<html lang=\"en\"><head>\n<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1,viewport-fit=cover\">\n<title>Horus Devices</title>\n<link rel=\"manifest\" href=\"/manifest.webmanifest\">\n<meta name=\"theme-color\" content=\"#000000\">\n<meta name=\"mobile-web-app-capable\" content=\"yes\">\n<meta name=\"apple-mobile-web-app-capable\" content=\"yes\">\n<meta name=\"apple-mobile-web-app-title\" content=\"Horus\">\n<link rel=\"apple-touch-icon\" href=\"/icon-192.png\">\n<script>if(\"serviceWorker\"in navigator){addEventListener(\"load\",function(){navigator.serviceWorker.register(\"/sw.js\").catch(function(){})})}</script>\n<link rel=\"stylesheet\" href=\"/vendor/leaflet.css\">\n<style>\n:root{--bg:#f2f2f7;--card:#fff;--tx:#000;--sub:#8e8e93;--sep:#e5e5ea;--blue:#007aff;--red:#ff3b30;--green:#34c759;--orange:#ff9500}\n@media(prefers-color-scheme:dark){:root{--bg:#000;--card:#1c1c1e;--tx:#fff;--sub:#8e8e93;--sep:#38383a;--blue:#0a84ff;--red:#ff453a;--green:#30d158;--orange:#ff9f0a}}\n*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}\nbody{margin:0;background:var(--bg);color:var(--tx);font:16px/1.35 -apple-system,BlinkMacSystemFont,\"SF Pro Text\",\"Segoe UI\",Roboto,sans-serif;padding:env(safe-area-inset-top) 0 40px}\nheader{position:sticky;top:0;background:color-mix(in srgb,var(--bg) 85%,transparent);backdrop-filter:blur(14px);padding:14px 16px 10px;display:flex;justify-content:space-between;align-items:center;z-index:5}\nh1{margin:0;font-size:28px;font-weight:700}\n.sub{color:var(--sub);font-size:13px}\nmain{max-width:560px;margin:0 auto;padding:0 12px}\n.card{background:var(--card);border-radius:14px;margin:12px 0;padding:14px 16px}\n.row{display:flex;align-items:center;justify-content:space-between;gap:10px}\n.name{font-weight:600;font-size:17px}\n.dot{display:inline-block;width:9px;height:9px;border-radius:50%;margin-right:6px;background:var(--sub)}\n.on .dot{background:var(--green)}.warn .dot{background:var(--orange)}\n.btns{display:flex;gap:8px;margin-top:12px}\nheader button{white-space:nowrap}\nbutton{flex:1;border:0;border-radius:10px;padding:10px 8px;font:600 15px inherit;font-family:inherit;background:var(--bg);color:var(--blue);cursor:pointer}\nbutton.stop{color:var(--red)}button.start{color:var(--green)}\nbutton:disabled{opacity:.4}\n.note{font-size:12px;color:var(--sub);margin-top:8px}\ninput{width:100%;font-size:17px;padding:12px;border-radius:10px;border:1px solid var(--sep);background:var(--card);color:var(--tx);margin:10px 0}\nselect{flex:1;padding:10px;border-radius:10px;font-size:16px;background:var(--card);color:var(--tx);border:1px solid var(--sep)}\n.sheet{position:fixed;inset:0;background:rgba(0,0,0,.4);display:flex;align-items:flex-end;justify-content:center;z-index:9}\n.sheet>div{background:var(--card);width:100%;max-width:560px;border-radius:16px 16px 0 0;padding:16px;padding-bottom:calc(16px + env(safe-area-inset-bottom))}\n.sheet a,.sheet button{display:block;width:100%;text-align:center;text-decoration:none;margin-top:8px;padding:13px;border-radius:10px;background:var(--bg);color:var(--blue);font-weight:600}\n.hide{display:none}\n#mapbox{height:260px;border-radius:14px;overflow:hidden;margin:12px 0;background:var(--card)}#mapbox.hide{display:none}\n.pick{display:flex;gap:8px;align-items:center;margin:12px 0}\n.maplinks{display:flex;justify-content:space-between;font-size:12px;color:var(--sub)}.maplinks a{color:var(--blue);text-decoration:none}\n.badge{display:inline-block;font-size:11px;font-weight:700;border-radius:6px;padding:2px 6px;margin-left:6px;background:var(--blue);color:#fff;vertical-align:middle}\n.badge.on{background:var(--green)}.badge.off{background:var(--red)}.badge.sp{background:var(--sep);color:var(--sub)}\n.banner{border-radius:14px;margin:12px 0;padding:14px 16px;background:var(--card)}.banner.off{border:1px solid var(--orange)}\nbutton.live{background:var(--blue);color:#fff;margin-top:10px;width:100%}\n.audit{margin-top:6px}.audit>div{font-size:13px;padding:7px 0;border-top:1px solid var(--sep);line-height:1.3}\n.audit .ev{font-weight:600}.audit .when{color:var(--sub)}.audit a{color:var(--blue);text-decoration:none}\n.audit>div.blk{background:rgba(255,59,48,.10);border-left:3px solid var(--red);border-radius:8px;padding:8px 10px;margin:6px 0}\n.badge.blk{background:var(--red)}.audit .blkhead{font-weight:700;color:var(--red);padding:10px 0 2px}\n.audit button{display:inline-block;width:auto;flex:none;margin-top:6px;padding:5px 10px;font-size:12px;margin-right:6px}\nbutton.del{color:var(--red)}\na.lnk{color:var(--blue);font-weight:600;text-decoration:none;font-size:14px}\n.foot{display:flex;gap:8px;align-items:center;margin-top:12px}\n.foot button{flex:none;padding:8px 12px}\n.bar{display:flex;align-items:center;justify-content:space-between;gap:8px;margin:12px 0 2px}\n.bar button{flex:none;padding:7px 10px;font-size:13px}\n.chk{display:flex;align-items:center;gap:7px;font-size:13px;color:var(--sub);font-weight:600}\n.chk input{width:17px;height:17px;margin:0;flex:none}\n.audit>div{position:relative;padding-left:26px}\n.audit input.pick{position:absolute;left:0;top:9px;width:17px;height:17px;margin:0}\n/* Tab strip: five views, one at a time. Below 600 px the title block owns its line and\n   the strip sits under it, scrolling sideways so five tabs never squeeze or overlap. */\n.tabs{display:flex;gap:6px;flex:none;flex-wrap:wrap;justify-content:flex-end;margin-left:auto}\n.tabs a{flex:none;padding:7px 10px;font-size:14px;border-radius:10px;text-decoration:none;color:var(--blue);white-space:nowrap;font-weight:600}\n.tabs a.on{background:var(--blue);color:#fff}\n#out{flex:none;padding:7px 10px;font-size:14px}\nheader{flex-wrap:wrap;row-gap:8px;column-gap:12px;position:relative}\nheader .head{min-width:0}\n@media(max-width:600px){\n  header{display:block;padding:12px 14px 8px}\n  header .head{width:100%}\n  h1{font-size:24px}\n  .tabs{margin:8px 0 0;justify-content:flex-start;gap:4px;flex-wrap:wrap}\n  .tabs a{padding:6px 7px;font-size:12.5px}\n  header .head{padding-right:82px}\n  #out{position:absolute;top:10px;right:12px;padding:6px 9px;font-size:13px}\n  main{padding:0 10px}\n  #mapbox{height:220px}\n}\n</style></head><body>\n<header>\n  <div class=\"head\"><h1 id=\"h1\">Devices</h1><div class=\"sub\" id=\"meta\"></div></div>\n  <nav class=\"tabs\" id=\"tabs\">\n    <a href=\"#devices\" data-v=\"devices\">Devices</a>\n    <a href=\"#alerts\" data-v=\"alerts\">Alerts</a>\n    <a href=\"#trusted\" data-v=\"trusted\">Trusted</a>\n    <a href=\"#removals\" data-v=\"removals\">Removals</a>\n    <a href=\"#activity\" data-v=\"activity\">Activity</a>\n  </nav>\n  <button id=\"out\">Sign out</button>\n</header>\n<main id=\"view\"></main>\n<div id=\"sheet\" class=\"sheet hide\"><div><div class=\"name\" id=\"sname\"></div><div class=\"sub\">Open control with</div><div id=\"slinks\"></div><button id=\"sx\">Cancel</button></div></div>\n<script src=\"/vendor/leaflet.js\"></script>\n<script>\n\"use strict\";\nconst $=id=>document.getElementById(id);\nconst tok=()=>localStorage.getItem(\"horus_tok\");\nconst TITLES={devices:\"Devices\",alerts:\"Alerts\",trusted:\"Trusted\",removals:\"Removals\",activity:\"Activity\"};\nconst RETAIN_DAYS=14;\nlet devs=[],sel=localStorage.getItem(\"horus_sel\")||\"all\",timer=null,view=\"devices\";\nlet lmap=null,layer=null,lastView=\"\",lastSig=\"\";\nlet remState={},remRows=[],remDecided=[],remCount=0,remSub=\"\",trust=[],shipOn=true;\n\nasync function api(path,opt={}){\n  let r;\n  try{\n    r=await fetch(path,{...opt,headers:{...(opt.headers||{}),authorization:\"Bearer \"+(tok()||\"\"),\"content-type\":\"application/json\"}});\n  }catch(e){return {ok:false,error:\"the console could not reach the relay\"}}\n  if(r.status===401){localStorage.removeItem(\"horus_tok\");route();return {ok:false,error:\"signed out\"}}\n  let j=null;\n  try{j=await r.json()}catch(e){}\n  if(!r.ok)return {ok:false,error:(j&&j.error)||(\"the relay answered \"+r.status+\" and nothing else\")};\n  return j||{ok:false,error:\"the relay answered nothing\"};\n}\nfunction esc(s){return String(s??\"\").replace(/[&<>\"]/g,c=>({\"&\":\"&amp;\",\"<\":\"&lt;\",\">\":\"&gt;\",'\"':\"&quot;\"}[c]))}\nfunction ago(ms){const s=Math.round((Date.now()-ms)/1000);if(s<0)return \"just now\";if(s<60)return s+\"s ago\";if(s<3600)return Math.round(s/60)+\" min ago\";if(s<86400)return Math.round(s/3600)+\" h ago\";return Math.round(s/86400)+\" d ago\"}\nfunction when(at){return esc(new Date(at||0).toLocaleString())}\nfunction days(n){return Math.min(Math.max(Number(n)||RETAIN_DAYS,1),365)}\n\n// ---- Devices ---------------------------------------------------------------\nfunction devicesHtml(){\n  return '<div id=\"banner\"></div>'\n    +'<div id=\"pick\" class=\"pick hide\"><select id=\"sel\" aria-label=\"Device\"></select></div>'\n    +'<div id=\"mapbox\" class=\"hide\"></div><div id=\"maplinks\" class=\"maplinks\"></div>'\n    +'<div id=\"list\"></div>';\n}\nfunction shown(){return sel===\"all\"?devs:devs.filter(d=>d.id===sel)}\nfunction pickRender(){\n  const el=$(\"sel\");if(!el)return;\n  if(sel!==\"all\"&&!devs.some(d=>d.id===sel))sel=\"all\";\n  el.innerHTML='<option value=\"all\">All devices ('+devs.length+')</option>'+devs.map(d=>'<option value=\"'+esc(d.id)+'\">'+esc(d.name)+(d.online?\"\":\" (offline)\")+'</option>').join(\"\");\n  el.value=sel;\n  $(\"pick\").classList.toggle(\"hide\",!devs.length);\n}\nfunction banner(r){\n  const box=$(\"banner\");if(!box)return;\n  const n=r.online;let h=\"\";\n  if(!n)h='<div class=\"banner off\"><div class=\"name\">Offline</div><div class=\"sub\">No device is on right now. This page stays up. It will come alive as soon as one phone with Horus is on.</div></div>';\n  else{const l=r.leader;\n    h='<div class=\"banner\"><div class=\"name\">'+(l?esc(l.name)+\" is carrying the live server\":\"Choosing a leader...\")+'</div><div class=\"sub\">'+n+\" device\"+(n>1?\"s\":\"\")+\" on\"+(n>1?\" \u00b7 \"+(n-1)+\" ready to take over\":\" \u00b7 no spare yet\")+'</div>'\n    +(r.failover&&r.failover.from?'<div class=\"note\">Last switch: '+esc(r.failover.fromName||\"a device\")+\" \u2192 \"+esc(r.failover.toName||\"nobody\")+\" (\"+esc(r.failover.reason)+\"), \"+ago(r.failover.at)+\"</div>\":\"\")\n    +'<button class=\"live\" id=\"live\">Open live</button></div>'}\n  box.innerHTML=h;const b=$(\"live\");if(b)b.onclick=openLive;\n}\nasync function openLive(){\n  const b=$(\"live\");b.disabled=true;\n  try{const r=await fetch(\"/api/live\",{headers:{authorization:\"Bearer \"+tok()}});const j=await r.json();\n    if(j.ok)window.open(j.url,\"_blank\",\"noopener\");\n    else alert(j.reason===\"starting\"?\"The leader is starting. Try again in a few seconds.\":\"Live server is not ready yet.\");\n  }catch(e){}\n  b.disabled=false;\n}\nfunction mapRender(){\n  const box=$(\"mapbox\");if(!box)return;\n  const withLoc=shown().filter(d=>d.loc);\n  if(!withLoc.length||typeof L===\"undefined\"){\n    box.classList.add(\"hide\");\n    $(\"maplinks\").innerHTML=devs.length&&shown().length?'<span>No location from '+(sel===\"all\"?\"any device\":\"this device\")+' yet</span>':\"\";\n    return;\n  }\n  box.classList.remove(\"hide\");\n  if(!lmap){L.Icon.Default.prototype.options.imagePath=\"/vendor/images/\";lmap=L.map(box,{attributionControl:true});L.tileLayer(\"https://tile.openstreetmap.org/{z}/{x}/{y}.png\",{maxZoom:19,attribution:\"&copy; OpenStreetMap contributors\"}).addTo(lmap);layer=L.layerGroup().addTo(lmap)}\n  layer.clearLayers();const pts=[];\n  withLoc.forEach(d=>{const l=d.loc,m=L.marker([l.lat,l.lon]).addTo(layer);m.bindTooltip(d.name,{permanent:true,direction:\"top\",offset:[-15,-20]});if(l.acc>=0)L.circle([l.lat,l.lon],{radius:l.acc,weight:1,opacity:.4,fillOpacity:.1}).addTo(layer);pts.push([l.lat,l.lon])});\n  const sig=sel+\"|\"+withLoc.map(d=>d.id).join(\",\");\n  if(sig!==lastView){lastView=sig;if(pts.length===1)lmap.setView(pts[0],16);else lmap.fitBounds(pts,{padding:[30,30],maxZoom:16})}\n  setTimeout(()=>{if(lmap)lmap.invalidateSize()},50);\n  const one=withLoc.length===1?withLoc[0].loc:null;\n  $(\"maplinks\").innerHTML='<span data-loc-at=\"'+Math.max(...withLoc.map(d=>d.loc.at))+'\">Location '+ago(Math.max(...withLoc.map(d=>d.loc.at)))+'</span>'\n    +(one?'<a target=\"_blank\" rel=\"noopener\" href=\"https://www.openstreetmap.org/?mlat='+one.lat+\"&mlon=\"+one.lon+\"#map=17/\"+one.lat+\"/\"+one.lon+'\">Open map</a>':\"\");\n}\nfunction tickAgo(){\n  document.querySelectorAll(\"[data-seen]\").forEach(e=>{e.textContent=ago(+e.dataset.seen)});\n  document.querySelectorAll(\"[data-loc-at]\").forEach(e=>{e.textContent=\"Location \"+ago(+e.dataset.locAt)});\n}\nfunction deviceList(){\n  const el=$(\"list\");if(!el)return;\n  el.innerHTML=shown().map(d=>{\n    const st=!d.online?\"offline\":d.engine;const cls=!d.online?\"\":(d.engine===\"running\"?\"on\":\"warn\");\n    const canStop=d.online&&d.engine!==\"stopped\"&&!d.pending,canStart=d.online&&d.engine===\"stopped\"&&!d.pending;\n    const hasLink=d.engine===\"running\"&&(d.localUrl||d.publicUrl);\n    return `<div class=\"card ${cls}\"><div class=\"row\"><div><div class=\"name\"><span class=\"dot\"></span>${esc(d.name)}<span class=\"badge ${d.online?\"on\":\"off\"}\">${d.online?\"ONLINE\":\"OFFLINE\"}</span>${d.role===\"leader\"?'<span class=\"badge\">LEADER</span>':(d.online?'<span class=\"badge sp\">SPARE</span>':\"\")}${d.paused?'<span class=\"badge sp\">STOPPED BY YOU</span>':\"\"}</div><div class=\"sub\">${esc(st)} \u00b7 v${esc(d.version)} \u00b7 seen <span data-seen=\"${d.lastSeen}\">${ago(d.lastSeen)}</span></div></div></div>\n    <div class=\"btns\"><button class=\"start\" data-a=\"START\" data-id=\"${esc(d.id)}\" ${canStart?\"\":\"disabled\"}>Start</button><button class=\"stop\" data-a=\"STOP\" data-id=\"${esc(d.id)}\" ${canStop?\"\":\"disabled\"}>Stop</button><button data-a=\"OPEN\" data-id=\"${esc(d.id)}\" ${hasLink?\"\":\"disabled\"}>Control</button><button data-a=\"MAP\" data-id=\"${esc(d.id)}\" ${d.loc?\"\":\"disabled\"}>Map</button>${d.online?\"\":`<button data-a=\"FORGET\" data-id=\"${esc(d.id)}\">Remove</button>`}</div>\n    ${d.pending?`<div class=\"note\">${esc(d.pending)} queued, waiting for the phone (up to 30 s)</div>`:\"\"}\n    ${d.lastResult?`<div class=\"note\">Last: ${esc(d.lastResult.type)} ${d.lastResult.ok?\"done\":\"failed\"} ${ago(d.lastResult.at)}${d.lastResult.note?\" \u00b7 \"+esc(d.lastResult.note):\"\"}</div>`:\"\"}\n    ${!d.online?`<div class=\"note\">Offline phones cannot receive commands until they reconnect.</div>`:\"\"}</div>`}).join(\"\")\n    ||'<div class=\"card sub\">No devices yet. They appear after the first heartbeat.</div>';\n}\nasync function loadDevices(){\n  try{\n    const r=await api(\"/api/devices\");\n    devs=r.devices||[];\n    $(\"meta\").textContent=r.online+\" connected \u00b7 \"+devs.length+\" device\"+(devs.length===1?\"\":\"s\")+\" \u00b7 refreshes every 30 s\";\n    if(view!==\"devices\")return;\n    banner(r);\n    const sig=JSON.stringify(devs.map(d=>({...d,lastSeen:0,loc:d.loc&&{lat:d.loc.lat,lon:d.loc.lon,acc:d.loc.acc}})));\n    if(sig!==lastSig){lastSig=sig;pickRender();mapRender();deviceList()}\n    else tickAgo();\n  }catch(e){}\n}\n\n// ---- Alerts ----------------------------------------------------------------\nfunction alertsHtml(){\n  return '<div class=\"card\"><div class=\"row\"><div class=\"name\">Alerts and events</div></div>'\n    +'<div class=\"note\">Newest first. Alerts, ready notices and links are a chronological log. A removal request shows once per phone, the newest one, the same as the Removals tab; a cancelled request is not shown at all. Anything older than '+RETAIN_DAYS+' days is deleted on its own.</div>'\n    +'<div class=\"bar\"><label class=\"chk\"><input type=\"checkbox\" id=\"eall\">Select all</label><button id=\"edelsel\">Delete selected</button></div>'\n    +'<div id=\"elist\" class=\"audit\"></div>'\n    +'<div class=\"foot\"><select id=\"edays\" aria-label=\"Older than\">'\n    +[7,14,30].map(d=>'<option value=\"'+d+'\"'+(d===RETAIN_DAYS?\" selected\":\"\")+'>Older than '+d+' days</option>').join(\"\")\n    +'</select><button id=\"eprune\">Delete</button></div>'\n    +'<div class=\"note\" id=\"estate\"></div></div>';\n}\nconst EK={alert:[\"ALERT\",\"off\"],ready:[\"READY\",\"on\"],links:[\"LINKS\",\"\"],removal:[\"REMOVAL\",\"sp\"],foreign:[\"BLOCKED\",\"blk\"],enroll:[\"KEY\",\"on\"]};\nconst ET={alert:\"Protection alert\",ready:\"Remote control ready\",links:\"Access links\",removal:\"Removal request\",foreign:\"Blocked request from another device\",enroll:\"Device key issued\"};\nfunction remBadge(requestId,deviceId){\n  const st=remState[requestId];\n  if(!st)return ' <span class=\"badge sp\">NOT IN THE LIST</span>';\n  if(st===\"approved\")return ' <span class=\"badge on\">APPROVED</span>';\n  if(st===\"declined\")return ' <span class=\"badge blk\">DECLINED</span>';\n  if(st===\"superseded\")return ' <span class=\"badge sp\">SUPERSEDED</span>';\n  return ' <button class=\"appr\" data-dev=\"'+esc(deviceId||\"\")+'\" data-req=\"'+esc(requestId)+'\">Approve removal</button>';\n}\nfunction evRow(e){\n  const k=EK[e.kind]||[\"EVENT\",\"sp\"];\n  const who=esc(e.device||e.deviceId||\"unknown device\");\n  let extra=\"\";\n  if(e.kind===\"alert\")extra=(e.sub?esc(e.sub):\"\")+(e.reason?(e.sub?\" \u00b7 \":\"\")+esc(e.reason):\"\");\n  else if(e.kind===\"ready\"||e.kind===\"links\")extra=esc(e.networkType||\"\");\n  else if(e.kind===\"removal\")extra=(e.device?esc(e.device)+\" (the phone that asked)\":\"unknown phone\")+(e.requestId?\" request \"+esc(e.requestId):\"\")+(e.requestId?remBadge(e.requestId,e.deviceId||\"\"):\"\");\n  else if(e.kind===\"foreign\")extra=esc(e.sub||\"request\")+(e.deviceId?\" from \"+esc(e.deviceId):\"\")+(e.requestId?\" \u00b7 request \"+esc(e.requestId):\"\");\n  const links=[e.localUrl?'<a href=\"'+esc(e.localUrl)+'\" target=\"_blank\" rel=\"noopener\">Local link</a>':\"\",e.publicUrl?'<a href=\"'+esc(e.publicUrl)+'\" target=\"_blank\" rel=\"noopener\">Public link</a>':\"\"].filter(Boolean).join(\" \u00b7 \");\n  const pick=e.kind===\"removal\"&&e.deviceId\n    ?('<input type=\"checkbox\" class=\"pick\" data-pick-dev=\"'+esc(e.deviceId)+'\">')\n    :(e.seq?'<input type=\"checkbox\" class=\"pick\" data-pick-seq=\"'+esc(e.seq)+'\">':\"\");\n  const del=e.kind===\"removal\"&&e.deviceId\n    ?('<button class=\"del\" data-pick-dev=\"'+esc(e.deviceId)+'\">Delete</button>')\n    :(e.seq?'<button class=\"del\" data-del-seq=\"'+esc(e.seq)+'\">Delete</button>':\"\");\n  return '<div'+(e.kind===\"foreign\"?' class=\"blk\"':'')+'>'+pick+'<span class=\"ev\">'+esc(ET[e.kind]||e.kind)+'</span><span class=\"badge '+k[1]+'\">'+k[0]+'</span><br><span class=\"when\">'+who+' \u00b7 '+when(e.at||e.t)+(extra?' \u00b7 '+extra:'')+'</span>'+(links?'<br>'+links:'')+(del?'<br>'+del:'')+'</div>';\n}\nasync function loadAlerts(){\n  const el=$(\"elist\");if(!el)return;\n  try{\n    await loadRemovals(true);\n    const r=await api(\"/api/events?limit=100\");\n    const rows=r.entries||[];\n    const blk=rows.filter(e=>e.kind===\"foreign\");\n    const rest=rows.filter(e=>e.kind!==\"foreign\");\n    let h=\"\";\n    if(blk.length)h+='<div class=\"blkhead\">Blocked, waiting for your approval ('+blk.length+')</div>'+blk.map(evRow).join(\"\");\n    h+=rest.length?rest.map(evRow).join(\"\"):(blk.length?\"\":'<div class=\"when\">The log is empty. Alerts, ready notices and links are deleted after '+RETAIN_DAYS+' days, and a cancelled removal request is not listed here. '+((remDecided&&remDecided.length)?'<a class=\"lnk\" href=\"#removals/decided\">'+remDecided.length+' decided removal request'+(remDecided.length===1?'':'s')+' are held</a>.':'Alerts from the phone appear here as they arrive.')+'</div>');\n    el.innerHTML=h;\n    const all=$(\"eall\");if(all)all.checked=false;\n  }catch(e){\n    el.innerHTML='<div class=\"when\">Could not load the alerts.</div>';\n  }\n}\nasync function deleteEvents(seqs,btn){\n  if(!seqs.length)return;\n  if(!confirm(\"Delete \"+seqs.length+\" alert\"+(seqs.length===1?\"\":\"s\")+\"? They are removed from the relay, not just hidden here.\"))return;\n  if(btn)btn.disabled=true;\n  const r=await api(\"/api/events/delete\",{method:\"POST\",body:JSON.stringify({seqs})});\n  if(!r||!r.ok)alert(\"Not deleted: \"+((r&&r.error)||\"error\"));\n  else if(r.keptPending)alert(\"Deleted \"+r.deleted+\". Kept \"+r.keptPending+\" that are still pending.\");\n  await loadAlerts();\n}\nasync function deleteSelectedEvents(){\n  const seqs=[...document.querySelectorAll(\"#elist input.pick[data-pick-seq]:checked\")].map(c=>Number(c.dataset.pickSeq)).filter(Boolean);\n  const devs=[...document.querySelectorAll(\"#elist input.pick[data-pick-dev]:checked\")].map(c=>c.dataset.pickDev).filter(Boolean);\n  const total=seqs.length+devs.length;\n  if(!total){alert(\"Tick at least one alert first.\");return}\n  if(!confirm(\"Delete \"+total+\" row\"+(total===1?\"\":\"s\")+\"? They are removed from the relay, not just hidden here. A removal request takes that phone's request history with it.\"))return;\n  let deleted=0,kept=0,failed=\"\";\n  if(seqs.length){\n    const r=await api(\"/api/events/delete\",{method:\"POST\",body:JSON.stringify({seqs})});\n    if(r&&r.ok){deleted+=r.deleted||0;kept+=r.keptPending||0}else{failed+=((r&&r.error)||\"error\")+\" \"}\n  }\n  if(devs.length){\n    const r=await api(\"/api/removals/delete\",{method:\"POST\",body:JSON.stringify({deviceIds:devs})});\n    if(r&&r.ok){deleted+=r.deleted||0;kept+=r.keptPending||0}else{failed+=((r&&r.error)||\"error\")+\" \"}\n  }\n  if(failed)alert(\"Not deleted: \"+failed.trim());\n  else if(kept)alert(\"Deleted \"+deleted+\". Kept \"+kept+\" that are still pending.\");\n  await loadAlerts();\n}\nasync function pruneEvents(){\n  const d=days($(\"edays\")&&$(\"edays\").value);\n  if(!confirm(\"Delete every alert older than \"+d+\" days? Pending removal requests are kept.\"))return;\n  const r=await api(\"/api/events/prune\",{method:\"POST\",body:JSON.stringify({days:d})});\n  $(\"estate\").textContent=r&&r.ok?(\"Deleted \"+r.deleted+\" alert\"+(r.deleted===1?\"\":\"s\")+\" older than \"+d+\" days.\"):(\"Not deleted: \"+((r&&r.error)||\"error\"));\n  await loadAlerts();\n}\n\n// ---- Removals --------------------------------------------------------------\nfunction removalsHtml(){\n  const dec=remSub===\"decided\";\n  return '<div class=\"card\"><div class=\"row\"><div class=\"name\">Removal requests</div></div>'\n    +'<div class=\"note\">'+(dec\n      ?'Requests the console already decided, kept on the relay for '+RETAIN_DAYS+' days and then deleted on their own. Nothing here can be approved or cancelled; a decided request can only be deleted.'\n      :'One row per phone. The phone keeps one request at a time, so a newer request from the same phone updates this row instead of adding another, and the ids it replaced stay on the relay behind it. Approve signs the newest request for that phone. Cancel refuses the request and it leaves this list. A decided request is deleted on its own after '+RETAIN_DAYS+' days; a pending one is never deleted for you.')+'</div>'\n    +(dec?'':'<div class=\"bar\"><label class=\"chk\"><input type=\"checkbox\" id=\"rall\">Select all</label><button id=\"rdelsel\">Delete selected</button></div>')\n    +'<div id=\"rlist\" class=\"audit\"></div>'\n    +'<div class=\"note\" id=\"rempty\"></div>'\n    +'<div class=\"foot\">'+(dec\n      ?'<a class=\"lnk\" href=\"#removals\">Back to open requests</a>'\n      :'<select id=\"rdays\" aria-label=\"Older than\">'+[7,14,30].map(d=>'<option value=\"'+d+'\"'+(d===RETAIN_DAYS?\" selected\":\"\")+'>Decided before '+d+' days</option>').join(\"\")\n        +'</select><button id=\"rprune\">Delete</button>')\n    +'</div><div class=\"note\" id=\"rstate\"></div></div>';\n}\nfunction remRow(e,dec){\n  const st=e.state||\"pending\";\n  const sup=!!e.superseded;\n  const dev=esc(e.device||e.deviceId||\"unknown device\");\n  const rid=esc(e.requestId||\"\");\n  const badge=st===\"approved\"?'<span class=\"badge on\">APPROVED</span>':st===\"declined\"?'<span class=\"badge blk\">DECLINED</span>':(sup?'<span class=\"badge sp\">SUPERSEDED</span>':'<span class=\"badge sp\">PENDING</span>');\n  const until=(st===\"approved\"&&e.expiresAt)?' \u00b7 signed until '+esc(new Date(e.expiresAt*1000).toLocaleTimeString()):\"\";\n  const approve=(st===\"pending\"&&!sup)?('<button class=\"rapp\" data-dev=\"'+esc(e.deviceId||\"\")+'\" data-req=\"'+rid+'\">Approve</button>'):\"\";\n  const cancel=(st===\"pending\")?('<button class=\"rcan\" data-dev=\"'+esc(e.deviceId||\"\")+'\" data-req=\"'+rid+'\">Cancel</button>'):\"\";\n  const del=(st!==\"pending\")?('<button class=\"del\" data-pick-dev=\"'+esc(e.deviceId||\"\")+'\">Delete</button>'):\"\";\n  const pick=dec?'':'<input type=\"checkbox\" class=\"pick\" data-pick-dev=\"'+esc(e.deviceId||\"\")+'\">';\n  const why=sup?'<div class=\"when\">A newer request from this phone replaced this one, so it cannot be approved. Cancel it to close it out.</div>':\"\";\n  const hist=(e.history&&e.history.length)?('<div class=\"when\">'+e.history.length+' older request'+(e.history.length===1?\"\":\"s\")+' from this phone are kept on the relay behind this row.</div>'):\"\";\n  return '<div>'+pick+'<span class=\"ev\">Removal request</span>'+badge+'<br><span class=\"when\">'+dev+' \u00b7 '+when(e.at)+' \u00b7 request '+rid+until+'</span><br>'\n    +approve+cancel+del+why+hist+'</div>';\n}\nasync function loadRemovals(quiet){\n  try{\n    const r=await api(\"/api/removals\");\n    remRows=(r&&r.requests)||[];\n    remDecided=(r&&r.decided)||[];\n    remCount=(r&&r.count)||0;\n    remState={};\n    remRows.concat(remDecided).forEach(e=>{remState[e.requestId]=e.superseded?\"superseded\":(e.state||\"pending\")});\n    if(quiet)return;\n    const el=$(\"rlist\");if(!el)return;\n    if(remSub===\"decided\"){\n      el.innerHTML=remDecided.length?remDecided.map(e=>remRow(e,true)).join(\"\"):'<div class=\"when\">No decided request is held on the relay.</div>';\n      const emp=$(\"rempty\");if(emp)emp.textContent=\"\";\n      return;\n    }\n    el.innerHTML=remRows.map(e=>remRow(e,false)).join(\"\");\n    const emp=$(\"rempty\");\n    if(emp)emp.innerHTML=remRows.length?\"\":('Nothing is open right now. '+remDecided.length+' decided request'+(remDecided.length===1?' is':'s are')+' still held on the relay. <a class=\"lnk\" href=\"#removals/decided\">Show them</a>.');\n    const all=$(\"rall\");if(all)all.checked=false;\n  }catch(err){\n    if(!quiet){const el=$(\"rlist\");if(el)el.innerHTML='<div class=\"when\">Could not load the removal requests: '+esc(err&&err.message||err)+'</div>'}\n  }\n}\nasync function remAct(kind,dev,req,btn){\n  const ask=kind===\"approve\"\n    ?\"Lift the uninstall protection on \"+dev+\"? The phone removes it the next time it checks in, within about 30 seconds. Nothing on this page can put it back.\"\n    :\"Cancel this request? The phone will never receive a signature for it, and it cannot be approved afterwards.\";\n  if(!confirm(ask))return;\n  btn.disabled=true;\n  const r=await api(\"/api/removal/\"+kind,{method:\"POST\",body:JSON.stringify({deviceId:dev,requestId:req})});\n  if(!r||!r.ok)alert(\"Not \"+(kind===\"approve\"?\"approved\":\"cancelled\")+\": \"+((r&&r.error)||\"error\"));\n  await loadRemovals();\n}\nasync function deleteRemovals(devs,btn){\n  if(!devs.length)return;\n  if(!confirm(\"Delete \"+devs.length+\" request row\"+(devs.length===1?\"\":\"s\")+\"? The row and the request history behind it are removed from the relay.\"))return;\n  if(btn)btn.disabled=true;\n  const r=await api(\"/api/removals/delete\",{method:\"POST\",body:JSON.stringify({deviceIds:devs})});\n  if(!r||!r.ok)alert(\"Not deleted: \"+((r&&r.error)||\"error\"));\n  else if(r.keptPending)alert(\"Deleted \"+r.deleted+\". Kept \"+r.keptPending+\" that are still pending.\");\n  await loadRemovals();\n}\nfunction deleteSelectedRemovals(){\n  const devs=[...document.querySelectorAll(\"#rlist input.pick:checked\")].map(c=>c.dataset.pickDev).filter(Boolean);\n  if(!devs.length){alert(\"Tick at least one request first.\");return}\n  return deleteRemovals(devs);\n}\nasync function pruneRemovals(){\n  const d=days($(\"rdays\")&&$(\"rdays\").value);\n  if(!confirm(\"Delete every decided request from before \"+d+\" days? Pending requests are kept.\"))return;\n  const r=await api(\"/api/removals/prune\",{method:\"POST\",body:JSON.stringify({days:d})});\n  $(\"rstate\").textContent=r&&r.ok?(\"Deleted \"+r.deleted+\" decided request\"+(r.deleted===1?\"\":\"s\")+\" from before \"+d+\" days.\"):(\"Not deleted: \"+((r&&r.error)||\"error\"));\n  await loadRemovals();\n}\n\n// ---- Trusted ---------------------------------------------------------------\nfunction trustedHtml(){\n  return '<div class=\"card\"><div class=\"row\"><div class=\"name\">Trusted devices</div></div>'\n    +'<div class=\"note\">Only these device ids may register or send requests. Anything else is blocked and listed as pending approval.</div>'\n    +'<div id=\"tlist\" class=\"audit\"></div>'\n    +'<div class=\"note\" id=\"shipstate\"></div>'\n    +'<button id=\"shiptog\">Shipped key writes: on</button>'\n    +'<input id=\"tid\" placeholder=\"Device id to trust\" autocapitalize=\"off\" autocorrect=\"off\" spellcheck=\"false\">'\n    +'<button id=\"tadd\">Add device</button><div class=\"note\" id=\"terr\"></div></div>';\n}\nfunction trustRender(){\n  const el=$(\"tlist\");if(!el)return;\n  el.innerHTML=trust.length?trust.map((id,i)=>'<div><span class=\"ev\">'+esc(id)+'</span> <button class=\"trem\" data-i=\"'+i+'\">Remove</button></div>').join(\"\")\n    :'<div class=\"when\">No trusted device yet, so every device is blocked.</div>';\n}\nfunction shipRender(){\n  if(!$(\"shipstate\"))return;\n  shipOn=shipOn!==false;\n  $(\"shipstate\").textContent=shipOn?\"The key that ships inside the app can still write. Turn it off once every install has its own key.\":\"Only per-device keys can write. The shipped key is refused.\";\n  $(\"shiptog\").textContent=\"Shipped key writes: \"+(shipOn?\"on\":\"off\");\n}\nasync function loadTrust(){\n  try{const r=await api(\"/api/owner\");trust=r.deviceIds||[];shipOn=r.shippedKeyWrites!==false;shipRender();trustRender()}catch(e){}\n}\nasync function shipSave(){\n  try{const r=await api(\"/api/owner\",{method:\"POST\",body:JSON.stringify({shippedKeyWrites:shipOn})});$(\"terr\").textContent=r&&r.ok?\"Saved.\":\"Not saved: \"+((r&&r.error)||\"error\")}catch(e){$(\"terr\").textContent=\"Not saved.\"}\n}\nasync function trustSave(){\n  try{const r=await api(\"/api/owner\",{method:\"POST\",body:JSON.stringify({deviceIds:trust})});\n    if(r&&r.ok){trust=r.deviceIds||trust;trustRender();$(\"terr\").textContent=\"Saved.\"}\n    else{$(\"terr\").textContent=\"Not saved: \"+((r&&r.error)||\"error\")}\n  }catch(e){$(\"terr\").textContent=\"Not saved.\"}\n}\n\n// ---- Activity --------------------------------------------------------------\nfunction activityHtml(){\n  return '<div class=\"card\"><div class=\"row\"><div class=\"name\">Activity</div></div>'\n    +'<div class=\"note\">Sign-ins only, newest first. Last 2000 events.</div>'\n    +'<div id=\"alist\" class=\"audit\"></div></div>';\n}\nconst EV={\"login-ok\":\"Signed in\",\"login-bad\":\"Wrong password\",\"login-locked\":\"Locked out\"};\nasync function loadAudit(){\n  const el=$(\"alist\");if(!el)return;\n  try{\n    const r=await api(\"/api/audit?limit=200\");\n    const rows=r.entries||[];\n    el.innerHTML=rows.length?rows.map(e=>'<div><span class=\"ev\">'+esc(EV[e.ev]||e.ev)+'</span>'+(e.ip?' \u00b7 '+esc(e.ip):'')+'<br><span class=\"when\">'+when(e.t)+'</span></div>').join(\"\")\n      :'<div class=\"when\">Nothing recorded yet.</div>';\n  }catch(e){el.innerHTML='<div class=\"when\">Could not load.</div>'}\n}\n\n// ---- Routing ---------------------------------------------------------------\nfunction hashParts(){const raw=(location.hash||\"\").replace(/^#\\/?/,\"\").split(\"/\");return [TITLES[raw[0]]?raw[0]:\"devices\",raw[1]||\"\"]}\nfunction viewFromHash(){return hashParts()[0]}\nfunction loginHtml(){\n  return '<div class=\"card\"><div class=\"name\">Sign in</div><input id=\"pw\" type=\"password\" placeholder=\"Password\" autocomplete=\"current-password\"><button id=\"go\">Sign in</button><div class=\"note\" id=\"err\"></div></div>';\n}\nasync function doLogin(){\n  $(\"err\").textContent=\"\";\n  const r=await fetch(\"/api/login\",{method:\"POST\",headers:{\"content-type\":\"application/json\"},body:JSON.stringify({password:$(\"pw\").value})});\n  const j=await r.json().catch(()=>({}));\n  if(j.token){localStorage.setItem(\"horus_tok\",j.token);$(\"pw\").value=\"\";paint()}\n  else if(r.status===429){const m=Math.max(1,Math.ceil((j.retryAfterSec||60)/60));$(\"err\").textContent=\"Too many attempts. Try again in \"+m+\" minute\"+(m===1?\"\":\"s\")+\".\"}\n  else $(\"err\").textContent=\"Wrong password\";\n}\nfunction paint(){\n  const el=$(\"view\");\n  if(!tok()){\n    $(\"tabs\").classList.add(\"hide\");$(\"h1\").textContent=\"Devices\";$(\"meta\").textContent=\"\";\n    el.innerHTML=loginHtml();\n    $(\"go\").onclick=doLogin;\n    $(\"pw\").addEventListener(\"keydown\",e=>{if(e.key===\"Enter\")doLogin()});\n    return;\n  }\n  $(\"tabs\").classList.remove(\"hide\");\n  document.querySelectorAll(\"#tabs a\").forEach(a=>a.classList.toggle(\"on\",a.dataset.v===view));\n  $(\"h1\").textContent=TITLES[view];\n  lmap=null;layer=null;lastView=\"\";\n  if(view===\"devices\"){\n    el.innerHTML=devicesHtml();\n    $(\"sel\").onchange=()=>{sel=$(\"sel\").value;localStorage.setItem(\"horus_sel\",sel);lastView=\"\";mapRender();deviceList()};\n    loadDevices();\n  }else if(view===\"alerts\"){\n    el.innerHTML=alertsHtml();$(\"eprune\").onclick=pruneEvents;loadAlerts();\n  }else if(view===\"removals\"){\n    el.innerHTML=removalsHtml();const rp=$(\"rprune\");if(rp)rp.onclick=pruneRemovals;loadRemovals();\n  }else if(view===\"trusted\"){\n    el.innerHTML=trustedHtml();\n    $(\"shiptog\").onclick=()=>{if(shipOn&&!confirm(\"Refuse the shipped key for writes? An app build without its own key will stop working until this is turned back on.\"))return;shipOn=!shipOn;shipRender();shipSave()};\n    $(\"tadd\").onclick=()=>{const v=($(\"tid\").value||\"\").trim();if(!v)return;if(!/^[A-Za-z0-9_-]{8,64}$/.test(v)){$(\"terr\").textContent=\"That does not look like a device id.\";return}if(!trust.includes(v))trust.push(v);$(\"tid\").value=\"\";trustSave()};\n    $(\"tlist\").onclick=e=>{const b=e.target.closest(\"button.trem\");if(!b)return;if(!confirm(\"Stop trusting this device? Its requests will be blocked from now on.\"))return;trust.splice(Number(b.dataset.i),1);trustSave()};\n    loadTrust();\n  }else{\n    el.innerHTML=activityHtml();loadAudit();\n  }\n}\nfunction route(){const hp=hashParts();view=hp[0];remSub=hp[1];paint()}\nwindow.addEventListener(\"hashchange\",route);\n$(\"out\").onclick=()=>{localStorage.removeItem(\"horus_tok\");route()};\n$(\"sx\").onclick=()=>$(\"sheet\").classList.add(\"hide\");\n$(\"view\").addEventListener(\"change\",e=>{\n  const t=e.target;\n  if(t.id===\"eall\")document.querySelectorAll(\"#elist input.pick\").forEach(c=>{c.checked=t.checked});\n  if(t.id===\"rall\")document.querySelectorAll(\"#rlist input.pick\").forEach(c=>{c.checked=t.checked});\n});\n$(\"view\").addEventListener(\"click\",async e=>{\n  const b=e.target.closest(\"button\");\n  if(!b||b.disabled)return;\n  if(b.id===\"edelsel\")return deleteSelectedEvents();\n  if(b.id===\"rdelsel\")return deleteSelectedRemovals();\n  if(b.classList.contains(\"del\")){\n    if(b.dataset.delSeq)return deleteEvents([Number(b.dataset.delSeq)],b);\n    if(b.dataset.pickDev&&$(\"rlist\"))return deleteRemovals([b.dataset.pickDev],b);\n    if(b.dataset.pickDev)return deleteRemovals([b.dataset.pickDev],b);\n    return;\n  }\n  if(b.classList.contains(\"appr\")||b.classList.contains(\"rapp\"))return remAct(\"approve\",b.dataset.dev,b.dataset.req,b);\n  if(b.classList.contains(\"rcan\"))return remAct(\"cancel\",b.dataset.dev,b.dataset.req,b);\n  if(!b.dataset.a)return;\n  const id=b.dataset.id,a=b.dataset.a;\n  const d=devs.find(x=>x.id===id);\n  if(!d)return;\n  if(a===\"MAP\"){sel=id;localStorage.setItem(\"horus_sel\",sel);lastView=\"\";pickRender();mapRender();deviceList();scrollTo({top:0,behavior:\"smooth\"});return}\n  if(a===\"OPEN\"){\n    const ls=[d.publicUrl,d.localUrl].filter(Boolean);\n    if(ls.length===1){window.open(ls[0],\"_blank\",\"noopener\");return}\n    $(\"sname\").textContent=d.name;\n    $(\"slinks\").innerHTML=(d.localUrl?'<a target=\"_blank\" rel=\"noopener\" href=\"'+esc(d.localUrl)+'\">Local network link</a>':\"\")+(d.publicUrl?'<a target=\"_blank\" rel=\"noopener\" href=\"'+esc(d.publicUrl)+'\">Any-network link</a>':\"\");\n    $(\"sheet\").classList.remove(\"hide\");return;\n  }\n  if(a===\"FORGET\"){\n    if(!confirm(\"Remove \"+d.name+\" (offline) from the list? It comes back by itself if it connects again.\"))return;\n    b.disabled=true;await api(\"/api/devices/\"+encodeURIComponent(id),{method:\"DELETE\"});loadDevices();return;\n  }\n  if(a===\"STOP\"&&!confirm(\"Stop the engine on \"+d.name+\"? Its console will close.\"))return;\n  b.disabled=true;\n  await api(\"/api/devices/\"+encodeURIComponent(id)+\"/command\",{method:\"POST\",body:JSON.stringify({type:a})});\n  loadDevices();\n});\nfunction refresh(){\n  if(!tok())return;\n  loadDevices();\n  if(view===\"alerts\")loadAlerts();\n  else if(view===\"removals\")loadRemovals();\n  else if(view===\"activity\")loadAudit();\n}\nclearInterval(timer);\ntimer=setInterval(refresh,30000);\ndocument.addEventListener(\"visibilitychange\",()=>{if(!document.hidden&&tok())refresh()});\nroute();\n</script></body></html>\n";
var CONSOLE_HEADERS = { "content-type": "text/html; charset=utf-8", "x-content-type-options": "nosniff", "cache-control": "no-store" };
async function consolePage(env, url) {
  const a = await env.ASSETS.fetch(new URL("/", url).toString());
  if (a && a.ok) {
    const h = new Headers(a.headers);
    for (const k of Object.keys(CONSOLE_HEADERS)) h.set(k, CONSOLE_HEADERS[k]);
    return new Response(a.body, { status: 200, headers: h });
  }
  return new Response(PAGE_HTML, { headers: CONSOLE_HEADERS });
}
__name(consolePage, "consolePage");
// Asset files are uploaded with whatever type the uploader sent, and the store keeps that type,
// so a stylesheet could arrive as application/octet-stream and a browser refuses to apply it.
// The type is set here from the extension instead, in one place, for every asset the page asks for.
var ASSET_TYPES = {
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "application/javascript; charset=utf-8",
  ".json": "application/json",
  ".webmanifest": "application/manifest+json",
  ".png": "image/png",
  ".svg": "image/svg+xml",
  ".ico": "image/x-icon",
  ".jpg": "image/jpeg",
  ".jpeg": "image/jpeg",
  ".webp": "image/webp",
  ".txt": "text/plain; charset=utf-8",
  ".woff2": "font/woff2"
};
async function assetPage(env, req, url) {
  const r = await env.ASSETS.fetch(req);
  if (!r || !r.ok) return r;
  const path = url.pathname;
  const dot = path.lastIndexOf(".");
  const ext = dot < 0 ? "" : path.slice(dot).toLowerCase();
  const type = ASSET_TYPES[ext];
  if (!type) return r;
  const h = new Headers(r.headers);
  h.set("content-type", type);
  h.set("x-content-type-options", "nosniff");
  return new Response(r.body, { status: r.status, headers: h });
}
__name(assetPage, "assetPage");
var worker_default = {
  async fetch(req, env, ctx) {
    const url = new URL(req.url);
    const p = url.pathname;
    if (!p.startsWith("/api/")) {
      // The console is the deployed asset, never a copy compiled into this bundle, so a page edit
      // is one asset upload and the served type is always HTML rather than whatever the uploader
      // stored. The embedded copy stays only as a fallback for when the asset layer cannot answer.
      if (p === "/" || p === "/index.html" || p === "/app") return consolePage(env, url);
      return assetPage(env, req, url);
    }
    if (p === "/api/status" && req.method === "GET") {
      const h = env.HUB.get(env.HUB.idFromName("main"));
      return h.fetch("https://hub/status", { method: "GET" });
    }
    if (p === "/api/diag" && req.method === "GET") {
      if (!env.DIAG_KEY || !safeEq(bearer(req), env.DIAG_KEY)) return json({ error: "unauthorized" }, 401);
      const h = env.HUB.get(env.HUB.idFromName("main"));
      return h.fetch("https://hub/diag", { method: "GET" });
    }
    if (p === "/api/console-loc") {
      const cors = { "access-control-allow-origin": "*", "access-control-allow-methods": "GET", "cache-control": "no-store" };
      if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: cors });
      if (req.method !== "GET") return json({ error: "not found" }, 405);
      const k = new URL(req.url).searchParams.get("k") || "";
      const h = env.HUB.get(env.HUB.idFromName("main"));
      const r = await h.fetch("https://hub/console-loc", { method: "POST", body: JSON.stringify({ k }) });
      return new Response(await r.text(), { status: r.status, headers: { "content-type": "application/json", ...cors } });
    }
    if (p === "/api/login" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      const r = await authStub(env).fetch("https://auth/login", {
        method: "POST",
        body: JSON.stringify({
          password: typeof b.password === "string" ? b.password : "",
          ip: req.headers.get("cf-connecting-ip") || "unknown"
        })
      });
      const out = await r.json().catch(() => ({}));
      if (out.locked) return json({ error: "locked", retryAfterSec: out.retryAfterSec || 60 }, 429);
      if (!out.ok) return json({ error: "bad password" }, 401);
      const exp = String(Date.now() + SESSION_MS);
      return json({ token: exp + "." + await hmac(env.SESSION_SECRET, "s" + exp) });
    }
    const hub = env.HUB.get(env.HUB.idFromName("main"));
    const forward = /* @__PURE__ */ __name((path, init) => hub.fetch("https://hub" + path, init), "forward");
    if (p === "/api/device/events") {
      if (!env.EVENT_TOKEN || !safeEq(bearer(req), env.EVENT_TOKEN)) return json({ error: "unauthorized" }, 401);
      if (req.method !== "GET") return json({ error: "method not allowed" }, 405);
      return forward("/device-events" + url.search, { method: "GET" });
    }
    if (p === "/api/reports") {
      if (!env.EVENT_TOKEN || !safeEq(bearer(req), env.EVENT_TOKEN)) return json({ ok: false, error: "unauthorized" }, 401);
      if (req.method !== "GET") return json({ ok: false, error: "method not allowed" }, 405);
      return forward("/reports" + url.search, { method: "GET" });
    }
    if (p.startsWith("/api/device/")) {
      const target = p.replace("/api/device", "");
      const raw = req.method === "POST" ? await req.text() : "";
      let db = {};
      if (raw) {
        try {
          db = JSON.parse(raw);
        } catch (_) {
          db = {};
        }
      }
      const key = bearer(req);
      const shipped = !!env.DEVICE_KEY && safeEq(key, env.DEVICE_KEY);
      let viaDevice = false;
      if (!shipped) {
        const claimed = String(db.deviceId || db.id || "").trim().slice(0, 64);
        const want = claimed ? await deviceKeyFor(env, claimed) : "";
        if (!want || !safeEq(key, want)) return json({ error: "unauthorized" }, 401);
        viaDevice = true;
      } else if (target !== "/enroll" && !await shippedWritesOn(env, forward)) {
        return json({ error: "unauthorized", enroll: false }, 401);
      }
      if (target === "/report") {
        if (req.method !== "POST") return json({ ok: false, error: "method not allowed" }, 405);
        if (!viaDevice) return json({ ok: false, error: "per-device key required" }, 401);
        if (raw.length > REPORT_MAX + 1024) return json({ ok: false, error: "report too large", maxBytes: REPORT_MAX }, 413);
        return forward("/report", { method: "POST", body: raw });
      }
      if (target === "/enroll") {
        if (req.method !== "POST") return json({ error: "method not allowed" }, 405);
        if (!viaDevice && !await shippedWritesOn(env, forward)) return json({ error: "enroll closed", enroll: false }, 403);
        return forward("/enroll", { method: "POST", body: JSON.stringify({ deviceId: String(db.deviceId || "").trim(), via: viaDevice ? "device" : "shipped" }) });
      }
      // The device key ships inside a public APK. Only the paths the app actually uses stay
      // reachable with it; anything else under this prefix is not a device route.
      if (!DEVICE_INPUT_PATHS.has(target)) return json({ error: "not found" }, 404);
      return forward(target + url.search, { method: req.method, body: req.method === "POST" ? raw : void 0 });
    }
    if (!await sessionOk(req, env)) return json({ error: "unauthorized" }, 401);
    if (p === "/api/owner" && req.method === "GET") return forward("/owner-get", { method: "GET" });
    if (p === "/api/owner" && req.method === "POST") {
      const ob = await req.json().catch(() => ({}));
      const touchesIds = !!(ob.deviceIds || ob.deviceId);
      if (typeof ob.shippedKeyWrites === "boolean") {
        const r = await forward("/ship-set", { method: "POST", body: JSON.stringify({ on: ob.shippedKeyWrites }) });
        if (!touchesIds) return r;
      }
      return forward("/owner-set", { method: "POST", body: JSON.stringify({ deviceId: ob.deviceId, deviceIds: ob.deviceIds }) });
    }
    if (p === "/api/audit" && req.method === "GET") {
      const limit = Math.min(Math.max(Number(url.searchParams.get("limit")) || 100, 1), 500);
      const r = await authStub(env).fetch("https://auth/audit?limit=" + limit, { method: "GET" });
      return json(await r.json());
    }
    if (p === "/api/removals" && req.method === "GET") return forward("/removal-list", { method: "GET" });
    if (p === "/api/removal/cancel" && req.method === "POST") {
      const cb = await req.json().catch(() => ({}));
      return forward("/removal-cancel", { method: "POST", body: JSON.stringify({ deviceId: cb.deviceId, requestId: cb.requestId }) });
    }
    if (p === "/api/events" && req.method === "GET") {
      const limit = Math.min(Math.max(Number(url.searchParams.get("limit")) || 100, 1), 500);
      return forward("/events?limit=" + limit, { method: "GET" });
    }
    if (p === "/api/events/delete" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      return forward("/events-delete", { method: "POST", body: JSON.stringify({ seq: b.seq, seqs: b.seqs }) });
    }
    if (p === "/api/events/prune" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      return forward("/events-prune", { method: "POST", body: JSON.stringify({ days: Number(b.days) }) });
    }
    if (p === "/api/removals/delete" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      return forward("/removal-delete", { method: "POST", body: JSON.stringify({ requestId: b.requestId, requestIds: b.requestIds, deviceId: b.deviceId, deviceIds: b.deviceIds }) });
    }
    if (p === "/api/removals/prune" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      return forward("/removals-prune", { method: "POST", body: JSON.stringify({ days: Number(b.days) }) });
    }
    if (p === "/api/devices" && req.method === "GET") return forward("/list", { method: "GET" });
    if (p === "/api/live" && req.method === "GET") return forward("/live", { method: "GET" });
    const m = p.match(/^\/api\/devices\/([^/]+)\/command$/);
    if (m && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      return forward("/command", { method: "POST", body: JSON.stringify({ id: decodeURIComponent(m[1]), type: b.type }) });
    }
    const d = p.match(/^\/api\/devices\/([^/]+)$/);
    if (d && req.method === "DELETE") return forward("/forget", { method: "POST", body: JSON.stringify({ id: decodeURIComponent(d[1]) }) });
    if (p === "/api/removal/approve" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      const deviceId = String(b.deviceId || "").trim().slice(0, 64);
      const requestId = String(b.requestId || "").trim().slice(0, 64);
      if (!deviceId || !requestId) return json({ error: "deviceId and requestId are required" }, 400);
      const key = await approvalKey(env);
      if (!key.ok) return json({ error: key.error }, key.status);
      const expiresAt = Math.floor(Date.now() / 1000) + APPROVAL_TTL_SEC;
      const canonical = "CURBOX-UNLOCK-V1|" + deviceId + "|" + requestId + "|" + expiresAt;
      const signature = bytesToB64(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key.key, enc.encode(canonical)));
      return forward("/removal-approve", { method: "POST", body: JSON.stringify({ deviceId, requestId, expiresAt, signature }) });
    }
    return json({ error: "not found" }, 404);
  }
};
// ---- Signed removal approvals -------------------------------------------------
// The app only accepts an approval signed with the private half of the key compiled into it, so
// the public half is derived from APPROVAL_KEY and compared with that key before anything is
// signed. A wrong key is then a refusal on the console, never a bad signature on the phone.
var APPROVAL_PUBLIC_KEY_B64 = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAqLcjBSDPu7ifAJFj8AVGq93eM4UAgP/c46fdYxunDFqLoi+uYy+GpzJTmSeJg2nNnhEcPw1z4GxNKAWBZsGbKfSmJ+N+cGCNMatFjEXxkFUx7KRMEf9QR23yleZillpYIdjmHG5zefaPgzh/morkc9oEEfhWD4hK9lVte6/HRiOdbE3IXQyD2EXvK4ONPZDu/7WJVWelwC1OoTX2vDr0I6xhmV5/ZYJALhliUt7PWoI4FDWxrYm9SuxXtTi3eZoBBzYMKIDDK/RRWynvN4pLyyD2XEmxW7PfUCKHsua6x0g3BFnJJjIzFt+64miIYdyxo57Sviq0CsusEpB5jOPfvQIDAQAB";
var APPROVAL_TTL_SEC = 600;
var approvalKeyCache = null;
function bytesToB64(buf) {
  const b = new Uint8Array(buf);
  let s = "";
  for (let i = 0; i < b.length; i++) s += String.fromCharCode(b[i]);
  return btoa(s);
}
// Wraps a PKCS#1 RSAPrivateKey into a PKCS#8 PrivateKeyInfo, which is what WebCrypto imports.
function pkcs1ToPkcs8(der) {
  const head = [48, 130, 0, 0, 2, 1, 0, 48, 13, 6, 9, 42, 134, 72, 134, 247, 13, 1, 1, 1, 5, 0, 4, 130, 0, 0];
  const out = new Uint8Array(head.length + der.length);
  out.set(head, 0);
  out.set(der, head.length);
  const content = head.length - 4 + der.length;
  out[2] = (content >> 8) & 255;
  out[3] = content & 255;
  out[24] = (der.length >> 8) & 255;
  out[25] = der.length & 255;
  return out;
}
async function approvalKey(env) {
  if (approvalKeyCache) return approvalKeyCache;
  const raw = String(env.APPROVAL_KEY || "").trim();
  if (!raw) return approvalKeyCache = { ok: false, status: 501, error: "the approval key is not set on this Worker" };
  try {
    const b64 = raw.replace(/-----[A-Z ]+-----/g, "").replace(/\s+/g, "");
    let der = Uint8Array.from(atob(b64), (c) => c.charCodeAt(0));
    if (!raw.includes("BEGIN PRIVATE KEY") && raw.includes("BEGIN RSA PRIVATE KEY")) der = pkcs1ToPkcs8(der);
    const key = await crypto.subtle.importKey("pkcs8", der, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, true, ["sign"]);
    const mine = await crypto.subtle.exportKey("jwk", key);
    let want;
    try {
      const pub = await crypto.subtle.importKey("spki", Uint8Array.from(atob(APPROVAL_PUBLIC_KEY_B64), (c) => c.charCodeAt(0)), { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, true, ["verify"]);
      want = await crypto.subtle.exportKey("jwk", pub);
    } catch (e) {
      return approvalKeyCache = { ok: false, status: 409, error: "the key this app build accepts could not be read, so nothing was signed" };
    }
    if (mine.n !== want.n || mine.e !== want.e) return approvalKeyCache = { ok: false, status: 409, error: "the approval key is not the key this app build accepts, so nothing was signed" };
    return approvalKeyCache = { ok: true, key };
  } catch (e) {
    return approvalKeyCache = { ok: false, status: 400, error: "the approval key could not be read as an RSA private key" };
  }
}
// A per-device key is derived, never stored: same device id always gives the same key, so a
// reinstall can enroll again, and rotating PER_DEVICE_SECRET revokes every device key at once.
async function deviceKeyFor(env, deviceId) {
  const secret = env.PER_DEVICE_SECRET || "";
  if (!secret || !deviceId) return "";
  const k = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("HMAC", k, enc.encode("dev:" + deviceId));
  return [...new Uint8Array(sig)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
// The migration flag. On by default so an install that only knows the shipped key keeps working.
// Fails open on a storage error, so a Hub problem can never lock his phone out.
async function shippedWritesOn(env, forward) {
  if (String(env.SHIPPED_KEY_WRITES || "").toLowerCase() === "off") return false;
  try {
    const r = await forward("/ship-get", { method: "GET" });
    const j = await r.json();
    return j.on !== false;
  } catch (_) {
    return true;
  }
}
var FAIL_LIMIT = 3;
var REST_MS = 10 * 6e4;
function cleanDiag(g) {
  if (!g || typeof g !== "object") return null;
  const t = /* @__PURE__ */ __name((v) => String(v == null ? "" : v).replace(/[^\x20-\x7e]/g, " ").slice(0, 200), "t");
  return { extras: String(g.extras == null ? "" : g.extras).replace(/[^\x20-\x7e]/g, " ").slice(0, 700), engine: t(g.engine), location: t(g.location) };
}
__name(cleanDiag, "cleanDiag");
function cleanLoc(l, now) {
  if (!l || typeof l !== "object") return null;
  const lat = Number(l.lat), lon = Number(l.lon), acc = Number(l.acc), at = Number(l.at);
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return null;
  return {
    lat: Math.round(lat * 1e6) / 1e6,
    lon: Math.round(lon * 1e6) / 1e6,
    acc: Number.isFinite(acc) ? Math.round(acc) : -1,
    at: Number.isFinite(at) && at > 0 && at <= now + 6e4 ? at : now
  };
}
__name(cleanLoc, "cleanLoc");
var Hub = class {
  static {
    __name(this, "Hub");
  }
  constructor(state, env) {
    this.s = state.storage;
    this.env = env;
    this.online_ms = Number(env.ONLINE_MS) > 0 ? Number(env.ONLINE_MS) : DEFAULT_ONLINE_MS;
  }
  async load() {
    this.devs = /* @__PURE__ */ new Map();
    for (const [k, v] of await this.s.list({ prefix: "d:" })) this.devs.set(k.slice(2), v);
    this.lead = await this.s.get("lead") || { id: null, epoch: 0, since: 0 };
    this.fo = await this.s.get("failover") || null;
    this.dirtyLead = false;
    this.dirty = /* @__PURE__ */ new Set();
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
      if (cur.engine === "stopped") this.queueStart(cur, now);
      return;
    }
    const rank = /* @__PURE__ */ __name((d) => d.engine === "running" ? 0 : d.engine === "starting" ? 1 : 2, "rank");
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
      loc: d.loc || null
    };
  }
  async fetch(req) {
    const p = new URL(req.url).pathname;
    const body = req.method === "POST" ? await req.json().catch(() => ({})) : {};
    const now = Date.now();
    await this.load();
    if (DEVICE_INPUT_PATHS.has(p)) {
      const claimed = String(body.deviceId || body.id || "").trim().slice(0, 64);
      const owners = await this.ownerIds();
      if (claimed && !owners.includes(claimed)) {
        const seenKey = "fdev:" + claimed;
        const last = await this.s.get(seenKey) || 0;
        if (now - last > FOREIGN_PARK_MS) {
          await this.s.put(seenKey, now);
          const seq = (await this.s.get("eseq") || 0) + 1;
          await this.s.put("e:" + String(seq).padStart(10, "0"), {
            t: now,
            kind: "foreign",
            sub: p.slice(1).slice(0, 32),
            deviceId: claimed,
            device: String(body.deviceName || "").slice(0, 80),
            at: now,
            requestId: String(body.requestId || "").slice(0, 64),
            reason: "pending owner approval: " + p.slice(1) + " from a device that is not the trusted device",
            networkType: String(body.networkType || "").slice(0, 32),
            localUrl: null,
            publicUrl: null
          });
          await this.s.put("eseq", seq);
          if (seq % 25 === 0) await this.pruneEvents(seq);
          await this.pruneForeign(now);
        }
        return json({ error: "pending owner approval", pending: true, deviceId: claimed }, 403);
      }
    }
    if (p === "/removal-list") {
      if (req.method !== "GET") return json({ error: "method not allowed" }, 405);
      let all;
      try {
        all = await this.removalRows();
      } catch (e) {
        // Never answer an empty list when the read itself failed: an empty list reads as
        // "nothing to do" and hides a real fault behind a quiet 200.
        return json({ error: "the removal list could not be read: " + (e && e.message ? e.message : e) }, 500);
      }
      // count is how many requests the relay holds before the cancelled ones are hidden,
      // so a caller can tell "all decided" apart from "the store came back empty".
      // A cancelled request leaves the open list, as the owner asked, but the page must never
      // look mysteriously empty: the decided rows travel with the same answer so the console
      // can say how many are held and show them in their own view.
      const rows = all.filter((r) => !r.hidden);
      const decided = all.filter((r) => r.hidden).map((r) => ({
        requestId: r.requestId, deviceId: r.deviceId, device: r.device, at: r.at,
        state: r.state, decidedAt: r.decidedAt
      }));
      return json({ now, count: all.length, hidden: decided.length, requests: rows.slice(0, 200), decided: decided.slice(0, 200) });
    }
    if (p === "/removal-cancel") {
      if (req.method !== "POST") return json({ error: "method not allowed" }, 405);
      const deviceId = String(body.deviceId || "").trim().slice(0, 64);
      const requestId = String(body.requestId || "").trim().slice(0, 64);
      if (!requestId) return json({ error: "requestId is required" }, 400);
      const prior = await this.removalDecision(requestId);
      if (prior && prior.state === "approved") {
        return json({ error: "this request was already approved and signed; cancelling now cannot recall that signature" }, 409);
      }
      const target = this.devs.get(deviceId);
      if (target && target.approval && target.approval.requestId === requestId) {
        target.approval = null;
        this.dirty.add(deviceId);
        await this.flush();
      }
      await this.setRemovalDecision(requestId, { requestId, deviceId, device: target ? target.name : "", at: (prior && prior.at) || now, state: "declined", decidedAt: now, expiresAt: 0 });
      return json({ ok: true, requestId, state: "declined" });
    }
    if (p === "/removal-approve") {
      const deviceId = String(body.deviceId || "").trim().slice(0, 64);
      const requestId = String(body.requestId || "").trim().slice(0, 64);
      const expiresAt = Number(body.expiresAt) || 0;
      const signature = String(body.signature || "");
      if (!deviceId || !requestId || !expiresAt || !signature) return json({ error: "deviceId, requestId, expiresAt and signature are required" }, 400);
      const prior = await this.removalDecision(requestId);
      if (prior && prior.state === "declined") {
        return json({ error: "this request was declined on the console, so nothing was signed" }, 409);
      }
      const rows = await this.removalRows();
      const mine = rows.find((r) => r.requestId === requestId);
      if (mine && mine.superseded) {
        return json({ error: "a newer removal request from this phone replaced this one (" + mine.supersededBy + "), and the phone keeps only its newest request, so nothing was signed. Approve the newest request instead." }, 409);
      }
      const target = this.devs.get(deviceId);
      if (!target) return json({ error: "no device with that id has checked in" }, 404);
      target.approval = { deviceId, requestId, expiresAt, signature, at: now };
      this.dirty.add(deviceId);
      await this.flush();
      await this.setRemovalDecision(requestId, { requestId, deviceId, device: target.name, at: (prior && prior.at) || now, state: "approved", decidedAt: now, expiresAt });
      return json({ ok: true, device: target.name, requestId, expiresAt });
    }
    if (p === "/events-delete") {
      const list = Array.isArray(body.seqs) ? body.seqs : (body.seq ? [body.seq] : []);
      const seqs = list.map((n) => Number(n)).filter((n) => n > 0);
      if (!seqs.length) return json({ error: "seq or seqs is required" }, 400);
      const keys = [];
      let keptPending = 0;
      for (const seq of seqs) {
        const key = "e:" + String(seq).padStart(10, "0");
        const cur = await this.s.get(key);
        if (!cur) continue;
        if (cur.kind === "removal") {
          const d = await this.removalDecision(String(cur.requestId || ""));
          if (!d || (d.state !== "approved" && d.state !== "declined")) {
            keptPending++;
            continue;
          }
        }
        keys.push(key);
      }
      if (keys.length) await this.s.delete(keys);
      return json({ ok: true, deleted: keys.length, keptPending });
    }
    if (p === "/events-prune") {
      const days = Math.min(Math.max(Number(body.days) || RETENTION_DAYS, 1), 365);
      const cut = now - days * 86400000;
      const decisions = await this.removalDecisions();
      const stored = await this.s.list({ prefix: "e:", limit: 500 });
      const del = [];
      for (const [k, v] of stored) {
        if (!v) continue;
        const at = normTs(v.at || v.t);
        if (!at || at >= cut) continue;
        if (v.kind === "removal") {
          const d = decisions[String(v.requestId || "")];
          if (!d || (d.state !== "approved" && d.state !== "declined")) continue;
        }
        del.push(k);
      }
      if (del.length) await this.s.delete(del);
      return json({ ok: true, deleted: del.length, days });
    }
    if (p === "/removal-delete") {
      const rids = new Set();
      if (Array.isArray(body.requestIds)) body.requestIds.forEach((x) => rids.add(String(x).trim().slice(0, 64)));
      if (body.requestId) rids.add(String(body.requestId).trim().slice(0, 64));
      const devs = new Set();
      if (Array.isArray(body.deviceIds)) body.deviceIds.forEach((x) => devs.add(String(x).trim().slice(0, 64)));
      if (body.deviceId) devs.add(String(body.deviceId).trim().slice(0, 64));
      rids.delete("");
      devs.delete("");
      if (!rids.size && !devs.size) return json({ error: "requestId, requestIds, deviceId or deviceIds is required" }, 400);
      const decisions = await this.removalDecisions();
      for (const [rid, d] of Object.entries(decisions)) {
        if (devs.has(String(d.deviceId || ""))) rids.add(rid);
      }
      const stored = await this.s.list({ prefix: "e:", limit: 500 });
      const keys = new Set();
      let keptPending = 0;
      for (const [k, v] of stored) {
        if (!v || v.kind !== "removal") continue;
        const rid = String(v.requestId || "");
        if (!rids.has(rid) && !devs.has(String(v.deviceId || ""))) continue;
        const d = decisions[rid];
        if (d && d.state !== "approved" && d.state !== "declined") { keptPending++; continue; }
        keys.add(k);
        rids.add(rid);
      }
      for (const rid of rids) {
        const d = decisions[rid];
        if (!d) continue;
        if (d.state === "approved" || d.state === "declined") keys.add("rd:" + rid);
      }
      if (keys.size) await this.s.delete([...keys]);
      return json({ ok: true, deleted: keys.size, keptPending });
    }
    if (p === "/removals-prune") {
      const days = Math.min(Math.max(Number(body.days) || RETENTION_DAYS, 1), 365);
      const cut = now - days * 86400000;
      const decisions = await this.removalDecisions();
      const stored = await this.s.list({ prefix: "e:", limit: 500 });
      const keys = [];
      let count = 0;
      for (const [rid, d] of Object.entries(decisions)) {
        if (d.state !== "approved" && d.state !== "declined") continue;
        const at = normTs(d.decidedAt || d.at);
        if (!at || at >= cut) continue;
        keys.push("rd:" + rid);
        for (const [k, v] of stored) if (v && v.kind === "removal" && String(v.requestId || "") === rid) keys.push(k);
        count++;
      }
      if (keys.length) await this.s.delete([...new Set(keys)]);
      return json({ ok: true, deleted: count, days });
    }
    if (p === "/heartbeat") {
      const id = String(body.id || "").slice(0, 64);
      if (!id) return json({ error: "id required" }, 400);
      try {
        const lastAge = Number((await this.s.get("agePruneAt")) || 0);
        if (now - lastAge > 3600000) {
          await this.s.put("agePruneAt", now);
          await this.agePrune(now);
        }
      } catch (_) {}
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
        approval: prev.approval && prev.approval.expiresAt * 1000 > now ? prev.approval : null
      };
      this.devs.set(id, dev);
      this.dirty.add(id);
      for (const [oid, od] of [...this.devs]) {
        if (oid !== id && od.name === dev.name && now - od.lastSeen > 5 * 6e4) {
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
        commands: c ? [{ id: c.id, type: c.type }] : [],
        approval: dev.approval && dev.approval.expiresAt * 1000 > now ? dev.approval : null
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
            dev.restUntil = now + REST_MS;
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
      const diag = [...this.devs.values()].map((d) => ({ name: d.name, version: d.version, online: this.isOn(d, now), seenAgoSec: Math.round((now - d.lastSeen) / 1e3), diag: d.diag || null }));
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
      const devices = [...this.devs.values()].map((d) => this.view(d, now)).sort((a, b) => Number(b.role === "leader") - Number(a.role === "leader") || Number(b.online) - Number(a.online) || a.name.localeCompare(b.name));
      const l = this.devs.get(this.lead.id);
      return json({
        now,
        online: devices.filter((d) => d.online).length,
        leader: l ? { id: l.id, name: l.name, epoch: this.lead.epoch, since: this.lead.since } : null,
        failover: this.fo ? { ...this.fo, fromName: this.devs.get(this.fo.from)?.name || null, toName: this.devs.get(this.fo.to)?.name || null } : null,
        devices
      });
    }
    if (EVENT_PATHS.has(p)) {
      const kindName = EVENT_PATHS.get(p);
      const id = String(body.deviceId || "").trim().slice(0, 64);
      if (!id) return json({ error: "deviceId required" }, 400);
      const reasonIn = String(body.reason || "").trim();
      const networkIn = String(body.networkType || "").trim();
      const requestIn = String(body.requestId || "").trim();
      if (kindName === "alert" && !reasonIn) return json({ error: "reason required" }, 400);
      if ((kindName === "ready" || kindName === "links") && !networkIn) return json({ error: "networkType required" }, 400);
      if (kindName === "removal" && !requestIn) return json({ error: "requestId required" }, 400);
      const dev = this.devs.get(id);
      const at = Math.round(Number(body.at));
      const entry = {
        t: now,
        kind: EVENT_PATHS.get(p),
        sub: String(body.kind || "").slice(0, 32),
        deviceId: id,
        device: String(body.deviceName || "").slice(0, 80) || (dev ? dev.name : ""),
        at: Number.isFinite(at) && at > 0 ? at : now,
        requestId: String(body.requestId || "").slice(0, 64),
        reason: String(body.reason || "").slice(0, 300),
        networkType: String(body.networkType || "").slice(0, 32),
        localUrl: body.localUrl ? String(body.localUrl).slice(0, 300) : null,
        publicUrl: body.publicUrl ? String(body.publicUrl).slice(0, 300) : null
      };
      const seq = (await this.s.get("eseq") || 0) + 1;
      await this.s.put("e:" + String(seq).padStart(10, "0"), entry);
      await this.s.put("eseq", seq);
      if (seq % 25 === 0) await this.pruneEvents(seq);
      return json({ ok: true, seq, at: now });
    }
    if (p === "/ship-get") {
      const v = await this.s.get("ship");
      return json({ on: v === false ? false : true });
    }
    if (p === "/ship-set") {
      if (typeof body.on !== "boolean") return json({ error: "on must be true or false" }, 400);
      await this.s.put("ship", body.on);
      return json({ ok: true, on: body.on });
    }
    if (p === "/enroll") {
      const id = String(body.deviceId || "").trim().slice(0, 64);
      if (!id) return json({ error: "deviceId required" }, 400);
      if (!/^[A-Za-z0-9_-]{8,64}$/.test(id)) return json({ error: "deviceId invalid" }, 400);
      const devLog = ((await this.s.get("enr:" + id)) || []).filter((t) => now - t < 36e5);
      const allLog = ((await this.s.get("enrg")) || []).filter((t) => now - t < 36e5);
      if (devLog.length >= 5 || allLog.length >= 30) {
        const oldest = Math.min(devLog[0] || now, allLog[0] || now);
        return json({ error: "rate limited", retryAfterSec: Math.max(1, Math.ceil((oldest + 36e5 - now) / 1e3)) }, 429);
      }
      const owners = await this.ownerIds();
      if (!owners.includes(id)) {
        const seenKey = "fdev:" + id;
        const last = await this.s.get(seenKey) || 0;
        if (now - last > FOREIGN_PARK_MS) {
          await this.s.put(seenKey, now);
          const seq0 = (await this.s.get("eseq") || 0) + 1;
          await this.s.put("e:" + String(seq0).padStart(10, "0"), {
            t: now,
            kind: "foreign",
            sub: "enroll",
            deviceId: id,
            device: "",
            at: now,
            requestId: "",
            reason: "pending owner approval: enroll from a device that is not the trusted device",
            networkType: "",
            localUrl: null,
            publicUrl: null
          });
          await this.s.put("eseq", seq0);
          if (seq0 % 25 === 0) await this.pruneEvents(seq0);
        }
        return json({ error: "pending owner approval", pending: true, deviceId: id }, 403);
      }
      const key = await deviceKeyFor(this.env, id);
      if (!key) return json({ error: "enroll unavailable" }, 503);
      devLog.push(now);
      allLog.push(now);
      await this.s.put("enr:" + id, devLog);
      await this.s.put("enrg", allLog);
      const first = !(await this.s.get("enr1:" + id));
      await this.s.put("enr1:" + id, now);
      const seq = (await this.s.get("eseq") || 0) + 1;
      await this.s.put("e:" + String(seq).padStart(10, "0"), {
        t: now,
        kind: "enroll",
        sub: first ? "key issued" : "key re-issued",
        deviceId: id,
        device: "",
        at: now,
        requestId: "",
        reason: "",
        networkType: "",
        localUrl: null,
        publicUrl: null
      });
      await this.s.put("eseq", seq);
      if (seq % 25 === 0) await this.pruneEvents(seq);
      return json({ ok: true, deviceId: id, key, issued: first });
    }
    if (p === "/report") {
      const did = String(body.deviceId || "").trim().slice(0, 64);
      const text = typeof body.report === "string" ? body.report : "";
      if (!did) return json({ ok: false, error: "deviceId required" }, 400);
      if (!text) return json({ ok: false, error: "report required" }, 400);
      const size = enc.encode(text).length;
      if (size > REPORT_MAX) return json({ ok: false, error: "report too large", maxBytes: REPORT_MAX, size }, 413);
      const rl = ((await this.s.get("rrl:" + did)) || []).filter((t) => now - t < 36e5);
      if (rl.length >= 10) return json({ ok: false, error: "rate limited", retryAfterSec: Math.max(1, Math.ceil((rl[0] + 36e5 - now) / 1e3)) }, 429);
      rl.push(now);
      await this.s.put("rrl:" + did, rl);
      const seq = ((await this.s.get("rseq")) || 0) + 1;
      await this.s.put("rseq", seq);
      const id = "r" + seq;
      const chunks = [];
      let i = 0;
      while (i < text.length) {
        let end = Math.min(text.length, i + REPORT_CHUNK);
        const c = text.charCodeAt(end - 1);
        if (end < text.length && c >= 55296 && c <= 56319) end++;
        chunks.push(text.slice(i, end));
        i = end;
      }
      for (let n = 0; n < chunks.length; n++) await this.s.put("rc:" + seq + ":" + n, chunks[n]);
      const key = "r:" + String(seq).padStart(10, "0");
      await this.s.put(key, { id, deviceId: did, t: now, size, chunks: chunks.length, preview: text.slice(0, 140) });
      const idx = (await this.s.get("rpi:" + did)) || [];
      idx.push(seq);
      while (idx.length > 5) {
        const old = idx.shift();
        const oldKey = "r:" + String(old).padStart(10, "0");
        const meta = await this.s.get(oldKey);
        if (meta) {
          for (let n = 0; n < (meta.chunks || 0); n++) await this.s.delete("rc:" + old + ":" + n);
          await this.s.delete(oldKey);
        }
      }
      await this.s.put("rpi:" + did, idx);
      return json({ ok: true, id });
    }
    if (p === "/reports") {
      const q = new URL(req.url).searchParams;
      const want = String(q.get("id") || "").trim();
      if (want) {
        const m = /^r(\d{1,9})$/.exec(want);
        if (!m) return json({ ok: false, error: "not found" }, 404);
        const n0 = Number(m[1]);
        const meta = await this.s.get("r:" + String(n0).padStart(10, "0"));
        if (!meta) return json({ ok: false, error: "not found" }, 404);
        let text = "";
        for (let n = 0; n < (meta.chunks || 0); n++) text += (await this.s.get("rc:" + n0 + ":" + n)) || "";
        return json({ ok: true, id: meta.id, deviceId: meta.deviceId, t: meta.t, size: meta.size, text });
      }
      const limit = Math.min(Math.max(Number(q.get("limit")) || 50, 1), 200);
      const stored = await this.s.list({ prefix: "r:", limit, reverse: true });
      const reports = [];
      for (const [, v] of stored) reports.push({ id: v.id, deviceId: v.deviceId, t: v.t, size: v.size, preview: v.preview });
      return json({ ok: true, count: reports.length, reports });
    }
    if (p === "/owner-get") {
      const shipv = await this.s.get("ship");
      return json({ deviceIds: await this.ownerIds(), fallback: OWNER_DEVICES, shippedKeyWrites: shipv === false ? false : true });
    }
    if (p === "/owner-set") {
      const raw = Array.isArray(body.deviceIds) ? body.deviceIds : [body.deviceId];
      const ids = [...new Set(raw.map((v) => String(v || "").trim()).filter(Boolean))];
      if (!ids.length || ids.length > 10) return json({ error: "between 1 and 10 device ids required" }, 400);
      for (const id of ids) {
        if (!/^[A-Za-z0-9_-]{8,64}$/.test(id)) return json({ error: "invalid device id: " + id }, 400);
      }
      await this.s.put("owner", JSON.stringify(ids));
      return json({ ok: true, deviceIds: ids });
    }
    if (p === "/device-events") {
      if (req.method !== "GET") return json({ error: "method not allowed" }, 405);
      await this.pruneForeign(now);
      const q = new URL(req.url).searchParams;
      const limit = Math.min(Math.max(Number(q.get("limit")) || 50, 1), 200);
      const since = Math.max(Math.floor(Number(q.get("since")) || 0), 0);
      const top = await this.s.get("eseq") || 0;
      const entries = [];
      if (top > since) {
        const take = Math.min(limit, top - since);
        const stored = await this.s.list({ prefix: "e:", limit: take, reverse: true });
        for (const [k, v] of stored) {
          const seq = Number(k.slice(2));
          if (seq > since) entries.push({ seq, ...v });
        }
      }
      return json({ now, top, since, count: entries.length, entries });
    }
    if (p === "/events") {
      const limit = Math.min(Math.max(Number(new URL(req.url).searchParams.get("limit")) || 100, 1), 500);
      const stored = await this.s.list({ prefix: "e:", limit, reverse: true });
      // The feed is a chronological log, except for removal requests: the console shows one
      // request per phone, so the feed shows only the newest request for each phone and drops
      // the ids it replaced. A cancelled request is not shown at all.
      const rows = await this.removalRows();
      const newestFor = new Map(rows.map((r) => [String(r.deviceId || ""), r]));
      const entries = [];
      for (const [k, v] of stored) {
        if (v && v.kind === "removal") {
          const rid = String(v.requestId || "");
          const newest = newestFor.get(String(v.deviceId || ""));
          if (newest) {
            if (newest.requestId !== rid) continue;
            if (newest.hidden) continue;
          }
        }
        entries.push({ ...v, seq: Number(String(k).slice(2)) });
      }
      return json({ entries });
    }
    return json({ error: "not found" }, 404);
  }
  // Parked rows from devices that are not the trusted device are kept for an hour, so the
  // blocked list on the page never fills up with old attempts, including our own probes.
  // Removal requests: the decision the console made, keyed by request id, so the list and the
  // phone's approval agree and a refresh cannot flip a decided request back to pending.
  /**
   * Every removal request the relay still holds, newest first, each carrying
   * the console's decision and whether a newer request from the same device
   * has superseded it.
   *
   * The phone keeps one pending request at a time: a new request replaces the
   * id it had before. So an older pending request can never pass the phone's
   * own check (it answers WRONG_REQUEST) and must not be offered for approval.
   */
  async removalRows() {
    const decisions = await this.removalDecisions();
    const stored = await this.s.list({ prefix: "e:", limit: 500 });
    const seen = new Map();
    for (const [, v] of stored) {
      if (!v || v.kind !== "removal") continue;
      const rid = String(v.requestId || "").slice(0, 64);
      if (!rid || seen.has(rid)) continue;
      seen.set(rid, { requestId: rid, deviceId: String(v.deviceId || ""), device: String(v.device || ""), at: Number(v.at || v.t || 0) });
    }
    for (const [rid, d] of Object.entries(decisions)) {
      if (!seen.has(rid)) seen.set(rid, { requestId: rid, deviceId: d.deviceId || "", device: d.device || "", at: Number(d.at || 0) });
    }
    const all = [...seen.values()].map((r) => {
      const d = decisions[r.requestId] || {};
      return { requestId: r.requestId, deviceId: r.deviceId, device: r.device, at: r.at, state: d.state || "pending", decidedAt: d.decidedAt || 0, expiresAt: d.expiresAt || 0 };
    }).sort((a, b) => (b.at || 0) - (a.at || 0));
    // One row per device: the newest request wins and the ids it replaced become
    // that row's history, kept on the relay but never a row of their own.
    const byDevice = new Map();
    for (const r of all) {
      const key = String(r.deviceId || "");
      const cur = byDevice.get(key);
      if (!cur) {
        r.history = [];
        r.superseded = false;
        r.supersededBy = "";
        byDevice.set(key, r);
      } else {
        cur.history.push({ requestId: r.requestId, at: r.at, state: r.state });
      }
    }
    // A cancelled request leaves the page entirely. The decision stays on the
    // relay, so an approve of it is still refused. The row is flagged rather than
    // dropped, so the feed can still tell which request is the newest for a phone.
    const rows = [...byDevice.values()];
    for (const r of rows) r.hidden = r.state === "declined";
    return rows;
  }

  async removalDecisions() {
    const out = {};
    const stored = await this.s.list({ prefix: "rd:", limit: 500 });
    for (const [, v] of stored) {
      let d = v;
      // setRemovalDecision stores JSON text, so a decision comes back as a string here.
      // Reading it as an object silently dropped every decision and made every request
      // look pending, which is why a cancel answered ok and changed nothing.
      if (typeof d === "string") {
        try { d = JSON.parse(d); } catch (_) { continue; }
      }
      if (d && d.requestId) out[d.requestId] = d;
    }
    return out;
  }
  async removalDecision(requestId) {
    const raw = await this.s.get("rd:" + requestId);
    if (!raw) return null;
    try {
      return JSON.parse(String(raw));
    } catch (_) {
      return null;
    }
  }
  async setRemovalDecision(requestId, value) {
    await this.s.put("rd:" + requestId, JSON.stringify(value));
    const stored = await this.s.list({ prefix: "rd:", limit: 600 });
    if (stored.length > 500) await this.s.delete(stored.slice(0, stored.length - 500).map(([k]) => k));
    return value;
  }
  async pruneForeign(now) {
    const fcut = now - FOREIGN_PARK_MS;
    const ecut = now - ENROLL_KEEP_MS;
    const stored = await this.s.list({ prefix: "e:", limit: 500 });
    const del = [];
    for (const [k, v] of stored) {
      if (!v) continue;
      if (v.kind === "foreign" && (v.t || 0) < fcut) del.push(k);
      else if (v.kind === "enroll" && (v.t || 0) < ecut) del.push(k);
    }
    if (del.length) await this.s.delete(del);
    return del.length;
  }
  async ownerIds() {
    const stored = await this.s.get("owner");
    if (!stored) return OWNER_DEVICES.slice();
    try {
      const v = JSON.parse(String(stored));
      if (Array.isArray(v) && v.length) return v.map(String);
    } catch (_) {}
    return [String(stored)];
  }
  /**
   * Retention: drop device events older than RETENTION_DAYS, and decided removal
   * requests older than RETENTION_DAYS together with the event rows that carried
   * them. A pending request, or one with no decision at all, is never touched.
   */
  async agePrune(now) {
    const cut = now - RETENTION_DAYS * 86400000;
    const decisions = await this.removalDecisions();
    const stored = await this.s.list({ prefix: "e:", limit: 500 });
    const del = [];
    const decided = (rid) => {
      const d = decisions[String(rid || "")];
      return !!(d && (d.state === "approved" || d.state === "declined"));
    };
    for (const [k, v] of stored) {
      if (!v) continue;
      const at = normTs(v.at || v.t);
      if (!at || at >= cut) continue;
      if (v.kind === "removal" && !decided(v.requestId)) continue;
      del.push(k);
    }
    for (const [rid, d] of Object.entries(decisions)) {
      if (d.state !== "approved" && d.state !== "declined") continue;
      const at = normTs(d.decidedAt || d.at);
      if (!at || at >= cut) continue;
      del.push("rd:" + rid);
      for (const [k, v] of stored) if (v && v.kind === "removal" && String(v.requestId || "") === rid) del.push(k);
    }
    const keys = [...new Set(del)];
    if (keys.length) await this.s.delete(keys);
    return keys.length;
  }
  // Keep the newest EVENT_KEEP device events. Keys sort by their zero-padded sequence,
  // the same way the auth audit log prunes itself.
  async pruneEvents(seq) {
    const oldestKept = seq - EVENT_KEEP;
    if (oldestKept <= 25) return;
    const keys = [];
    for (let i = Math.max(1, oldestKept - 50); i < oldestKept; i++) {
      keys.push("e:" + String(i).padStart(10, "0"));
    }
    if (keys.length) await this.s.delete(keys);
  }
};
var Auth = class {
  static {
    __name(this, "Auth");
  }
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
  async login({ password, ip }, now) {
    const ipKey = "f:" + String(ip || "unknown").slice(0, 64);
    const perIp = await this.s.get(ipKey) || { n: 0, since: now, until: 0, logged: false };
    if (now - perIp.since > LOGIN_WINDOW_MS) {
      perIp.n = 0;
      perIp.since = now;
    }
    const lockedUntil = perIp.until || 0;
    if (lockedUntil > now) {
      if (!perIp.logged) {
        perIp.logged = true;
        await this.s.put(ipKey, perIp);
        await this.append({ ev: "login-locked", ip }, now);
      }
      return json({ locked: true, retryAfterSec: Math.ceil((lockedUntil - now) / 1e3) });
    }
    perIp.logged = false;
    const expected = this.env.PAGE_PASSWORD || "";
    const ok = typeof password === "string" && password.length > 0 && safeEq(password, expected);
    if (ok) {
      await this.s.delete(ipKey);
      await this.append({ ev: "login-ok", ip }, now);
      return json({ ok: true });
    }
    perIp.n = (perIp.n || 0) + 1;
    if (perIp.n >= LOGIN_MAX_FAILS) {
      perIp.until = now + LOGIN_LOCK_MS;
      perIp.logged = false;
    }
    await this.s.put(ipKey, perIp);
    await this.append({ ev: "login-bad", ip }, now);
    const delay = Number(this.env.LOGIN_DELAY_MS);
    await new Promise((r) => setTimeout(r, Number.isFinite(delay) ? delay : LOGIN_DELAY_MS));
    return json({ ok: false });
  }
  async append(row, now) {
    const ev = String(row.ev || "").slice(0, 40);
    if (!LOGIN_EVENTS.has(ev)) return json({ ok: false, refused: "not a login event" }, 400);
    const ip = String(row.ip || "").slice(0, 64);
    const seq = (await this.s.get("seq") || 0) + 1;
    const entry = { t: now, ev, ip };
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
};
export {
  Auth,
  Hub,
  worker_default as default
};
//# sourceMappingURL=worker.js.map
