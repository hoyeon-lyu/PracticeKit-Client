// Plugin Singleplayer relay — runs on a hosting service (e.g. Weirdhost Node.js bot server) and lets
// players join a Minecraft server that runs on your own computer. Uses ONE port for everything:
//   - your computer connects here with the secret token and keeps a control line open
//   - players connect to the same address/port; each one is handed to your computer over a new link
// No packages needed. Start file: relay.js
'use strict';
const net = require('net');
const crypto = require('crypto');

const TOKEN = '__TOKEN__';                       // written by the mod; keep this file private
// The hosting panel normally tells the program its port (SERVER_PORT). If the log shows a different port than the
// one in your panel, put that number here, e.g. const FIXED_PORT = 12345;
const FIXED_PORT = 0;
const PORT = FIXED_PORT || parseInt(process.env.SERVER_PORT || process.env.PORT || process.argv[2] || '25565', 10);
const MAGIC = 'PSPR1 ';
const MAX_PENDING = 64;
const VERSION = 2;                               // 2 = can also reach your computer through its 443 tunnel
const NTFY = (process.env.NTFY_URL || 'https://ntfy.sh').replace(/\/+$/, '');

let control = null;                              // socket from your computer
// When your computer's network blocks this port, it opens a tunnel over port 443 instead and sends its address
// here through ntfy.sh, encrypted with the secret. Players are then forwarded to that address.
let bridge = null;                               // { host, port, time }
const pending = new Map();                       // id -> { socket, chunks, timer }

function log(...a) { console.log(new Date().toISOString().slice(11, 19), ...a); }

function sha256(s) { return crypto.createHash('sha256').update(s, 'utf8').digest(); }
const KEY = sha256('pluginsp-relay-key|' + TOKEN);
const TOPIC = 'pluginsp-' + sha256('pluginsp-relay-topic|' + TOKEN).toString('hex').slice(0, 32);

function unseal(b64) {
  try {
    const raw = Buffer.from(String(b64).trim(), 'base64');
    if (raw.length < 12 + 16 + 1) return null;
    const d = crypto.createDecipheriv('aes-256-gcm', KEY, raw.subarray(0, 12));
    d.setAuthTag(raw.subarray(raw.length - 16));
    return Buffer.concat([d.update(raw.subarray(12, raw.length - 16)), d.final()]).toString('utf8');
  } catch (e) { return null; }
}

function onBridgeMessage(text) {
  const plain = unseal(text);
  if (!plain) return;
  const m = /^v1\|(\d+)\|([A-Za-z0-9.-]+):(\d{1,5})$/.exec(plain);
  if (!m) return;
  const time = Number(m[1]);
  if (Date.now() - time > 3 * 3600 * 1000) return;          // too old: that tunnel is long gone
  if (bridge && time <= bridge.time) return;                // never go back to an older address
  bridge = { host: m[2], port: Number(m[3]), time };
  log('your computer is reachable through its 443 tunnel');
}

// keeps one long-lived subscription open (cached messages first, then new ones)
function subscribe() {
  const lib = NTFY.startsWith('https:') ? require('https') : require('http');
  let retried = false;
  const again = (why) => {
    if (retried) return;
    retried = true;
    log('lost the 443 route listener (' + (why || 'closed') + '), retrying in 15 s');
    setTimeout(subscribe, 15000);
  };
  const req = lib.get(NTFY + '/' + TOPIC + '/json?since=3h', { headers: { 'User-Agent': 'PluginSP-relay' } }, (res) => {
    if (res.statusCode !== 200) { res.resume(); again('HTTP ' + res.statusCode); return; }
    if (!subscribe.ok) { subscribe.ok = true; log('listening for your computer\'s 443 route (ntfy.sh)'); }
    let buf = '';
    res.setEncoding('utf8');
    res.on('data', (c) => {
      buf += c;
      if (buf.length > 1e6) buf = '';
      let i;
      while ((i = buf.indexOf('\n')) >= 0) {
        const line = buf.slice(0, i); buf = buf.slice(i + 1);
        try { const ev = JSON.parse(line); if (ev.event === 'message') onBridgeMessage(ev.message); } catch (e) {}
      }
    });
    res.on('end', () => again('ended'));
    res.on('error', (e) => again(e.message));
  });
  req.on('error', (e) => { subscribe.ok = false; again(e.message); });
  req.setTimeout(120000, () => req.destroy());              // ntfy sends keepalives well within this
}

function sameToken(t) {
  const a = Buffer.from(String(t)), b = Buffer.from(TOKEN);
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

function dropPending(id) {
  const p = pending.get(id);
  if (!p) return;
  clearTimeout(p.timer);
  pending.delete(id);
  p.socket.destroy();
}

// allowHalfOpen: one side finishing sending must not cut off what the other side still sends
const server = net.createServer({ allowHalfOpen: true }, (sock) => {
  sock.setNoDelay(true);
  sock.on('error', () => {});
  let head = Buffer.alloc(0);
  let decided = false;
  const decideTimer = setTimeout(() => { if (!decided) sock.destroy(); }, 10000);

  const onData = (chunk) => {
    head = Buffer.concat([head, chunk]);
    // Minecraft packets start with a VarInt length and packet id 0x00, never with "PSPR1 "
    const prefix = head.subarray(0, MAGIC.length).toString('latin1');
    if (head.length >= MAGIC.length && prefix === MAGIC) {
      const nl = head.indexOf(10);
      if (nl < 0) { if (head.length > 256) sock.destroy(); return; }
      decided = true;
      clearTimeout(decideTimer);
      sock.removeListener('data', onData);
      const parts = head.subarray(0, nl).toString('latin1').trim().split(' ');
      const rest = head.subarray(nl + 1);
      if (parts[1] === 'CONTROL' && sameToken(parts[2])) {
        if (control) control.destroy();
        control = sock;
        sock.setKeepAlive(true, 15000);
        sock.write('OK\n');
        log('host connected from', sock.remoteAddress);
        const ping = setInterval(() => { if (control === sock) sock.write('PING\n'); }, 20000);
        sock.on('close', () => { clearInterval(ping); if (control === sock) { control = null; log('host disconnected'); } });
        sock.on('data', () => {});
      } else if (parts[1] === 'DATA' && sameToken(parts[2]) && pending.has(parts[3])) {
        const p = pending.get(parts[3]);
        clearTimeout(p.timer);
        pending.delete(parts[3]);
        for (const c of p.chunks) sock.write(c);
        if (rest.length) p.socket.write(rest);
        p.socket.pipe(sock);
        sock.pipe(p.socket);
        p.socket.resume();
        const end = () => { p.socket.destroy(); sock.destroy(); };
        p.socket.on('close', end);
        sock.on('close', end);
      } else {
        sock.destroy();
      }
      return;
    }
    if (head.length >= MAGIC.length || !MAGIC.startsWith(head.toString('latin1'))) {
      // a player
      decided = true;
      clearTimeout(decideTimer);
      sock.removeListener('data', onData);
      if (!control) { toBridge(sock, head); return; }
      if (pending.size >= MAX_PENDING) { sock.destroy(); return; }
      sock.pause();
      const id = crypto.randomBytes(8).toString('hex');
      const p = { socket: sock, chunks: [head], timer: setTimeout(() => dropPending(id), 15000) };
      pending.set(id, p);
      sock.on('close', () => { if (pending.has(id)) dropPending(id); });
      control.write('CONN ' + id + '\n');
    }
  };
  sock.on('data', onData);
});

function toBridge(player, first) {
  if (!bridge) { player.destroy(); return; }
  player.pause();
  const up = net.connect(bridge.port, bridge.host);
  up.setNoDelay(true);
  const end = () => { player.destroy(); up.destroy(); };
  up.setTimeout(10000, () => { if (!up.connecting) return; end(); });
  up.on('connect', () => {
    up.setTimeout(0);
    up.write(first);
    player.pipe(up);
    up.pipe(player);
    player.resume();
  });
  up.on('error', end);
  up.on('close', end);
  player.on('close', end);
}

server.on('error', (e) => { log('relay error:', e.message); process.exit(1); });
server.listen(PORT, '0.0.0.0', () => { log('relay v' + VERSION + ' ready on port', PORT, '- waiting for your computer'); subscribe(); });
