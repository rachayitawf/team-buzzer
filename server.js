const http = require('http');
const os = require('os');
const { spawn } = require('child_process');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { performance } = require('perf_hooks');
const { WebSocketServer } = require('ws');
const QRCode = require('qrcode');

let port = Number(process.env.PORT) || 3000;
const LEAD_MS = 1200;       // countdown before the buzzers open, so every phone opens at the same moment
const SETTLE_MS = 800;      // wait after the first buzz, so slower connections are ranked before anyone sees a result
const MAX_REWIND_MS = 1000; // the most network delay a buzz can be credited for
const MAX_PLAYERS = 200;
const MAX_ROOMS = 500;
const ROOM_IDLE_MS = 6 * 60 * 60 * 1000;
const LETTERS = 'ABCDEFGHJKLMNPQRSTUVWXYZ';

const now = () => performance.now();
const rooms = new Map();
// The packaged app carries the page inside the program; from source it is read from disk.
const page = globalThis.BUZZER_PAGE || fs.readFileSync(path.join(__dirname, 'public', 'index.html'));

const files = {};
for (const [name, type] of [['manifest.webmanifest', 'application/manifest+json'], ['sw.js', 'text/javascript'], ['icon-192.png', 'image/png'], ['icon-512.png', 'image/png'], ['apple-touch-icon.png', 'image/png']]) {
  try { files['/' + name] = { type, body: fs.readFileSync(path.join(__dirname, 'public', name)) }; } catch {} // not in the packaged desktop app
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://x');
  if (url.pathname === '/healthz') return res.end('ok');
  if (url.pathname === '/qr.svg') {
    const link = url.searchParams.get('u') || '';
    if (link.length > 200 || !/^https?:\/\/[^/]+\/\?g=[A-Z]{4}$/.test(link)) { res.statusCode = 400; return res.end(); }
    try {
      const svg = await QRCode.toString(link, { type: 'svg', margin: 1 });
      res.setHeader('Content-Type', 'image/svg+xml');
      return res.end(svg);
    } catch { res.statusCode = 500; return res.end(); }
  }
  const file = files[url.pathname];
  if (file) { res.setHeader('Content-Type', file.type); res.setHeader('Cache-Control', 'no-cache'); return res.end(file.body); }
  if (url.pathname !== '/') { res.statusCode = 404; return res.end('Not found'); }
  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  res.setHeader('Cache-Control', 'no-cache');
  res.end(page);
});

const wss = new WebSocketServer({ server, maxPayload: 2048 });

function cleanCode(c) {
  c = String(c || '').toUpperCase();
  return /^[A-Z]{4}$/.test(c) ? c : null;
}
// This computer's addresses on the local network, likeliest first.
function addresses() {
  const virtual = /docker|veth|vethernet|vmware|virtualbox|vbox|wsl|tailscale|zerotier|utun|tun|tap|bridge|br-/i;
  const found = [];
  for (const [name, list] of Object.entries(os.networkInterfaces())) {
    for (const a of list) {
      if (a.family !== 'IPv4' || a.internal || a.address.startsWith('169.254.')) continue;
      const rank = (virtual.test(name) ? 10 : 0) + (/^192\.168\./.test(a.address) ? 0 : /^10\./.test(a.address) ? 1 : 2);
      found.push([rank, a.address]);
    }
  }
  return found.sort((x, y) => x[0] - y[0]).map(f => f[1]);
}
function newCode() {
  let c;
  do c = Array.from({ length: 4 }, () => LETTERS[crypto.randomInt(LETTERS.length)]).join(''); while (rooms.has(c));
  return c;
}
function makeRoom(code, token) {
  const room = { code, token, hosts: new Set(), players: new Map(), round: 1, open: false,
    openedAt: 0, closedAt: 0, buzzes: [], settled: true, timer: null, touched: Date.now() };
  rooms.set(code, room);
  return room;
}
const send = (ws, m) => { if (ws && ws.readyState === 1) ws.send(JSON.stringify(m)); };

// Bursts (many buzzes or joins at once) go out as one update, so big games stay quick.
const BATCH_MS = 100;
function soon(room) { room.batch ||= setTimeout(broadcast, BATCH_MS, room); }

function broadcast(room) {
  clearTimeout(room.batch); room.batch = null;
  const shown = room.settled ? room.buzzes : [];
  const list = shown.map(b => ({ id: b.id, name: b.name, gap: Math.round(b.at - shown[0].at) }));
  const hostMsg = { t: 'host', code: room.code, round: room.round, open: room.open,
    opensIn: room.open ? Math.max(0, Math.round(room.openedAt - now())) : 0, settling: !room.settled, list,
    players: [...room.players.values()].map(p => ({ id: p.id, name: p.name, on: !!p.ws })) };
  for (const h of room.hosts) send(h, hostMsg);
  for (const p of room.players.values()) {
    const i = shown.findIndex(b => b.id === p.id);
    send(p.ws, { t: 'state', name: p.name, round: room.round, open: room.open,
      opensAt: room.open && p.ws && p.ws.offset !== null ? room.openedAt - p.ws.offset : 0, // on that phone's own clock
      buzzed: room.buzzes.some(b => b.id === p.id),
      pos: i + 1, gap: i < 0 ? 0 : list[i].gap, first: list[0] ? list[0].name : '' });
  }
}

function newRound(room) {
  clearTimeout(room.timer);
  Object.assign(room, { round: room.round + 1, buzzes: [], settled: true, open: true, openedAt: now() + LEAD_MS, closedAt: 0 });
}

// Rank by the moment of the press, not by when the message got here.
function takeBuzz(ws, m, arrived) {
  const { room, player } = ws;
  if (!room || !player || m.round !== room.round || !Number.isFinite(m.at)) return;
  if (room.buzzes.some(b => b.id === player.id)) return;
  const at = Math.min(arrived, Math.max(m.at + ws.offset, arrived - MAX_REWIND_MS, room.openedAt));
  // A press made before the host locked still counts if it was merely slow to arrive.
  if (!room.open && !(room.closedAt && at <= room.closedAt)) return;
  room.buzzes.push({ id: player.id, name: player.name, at });
  room.buzzes.sort((a, b) => a.at - b.at);
  if (room.buzzes.length === 1) {
    room.settled = false;
    room.timer = setTimeout(() => { room.settled = true; broadcast(room); }, SETTLE_MS);
  }
  soon(room);
}

function ping(ws) { ws.pingAt = now(); send(ws, { t: 'ping', s: ws.pingAt }); }

wss.on('connection', ws => {
  ws.samples = []; ws.offset = null; ws.queue = []; ws.seen = now();
  ping(ws);

  ws.on('message', raw => {
    const arrived = now();
    let m; try { m = JSON.parse(raw); } catch { return; }
    if (!m || typeof m !== 'object') return;
    ws.seen = arrived;
    if (ws.room) ws.room.touched = Date.now();

    if (m.t === 'pong') {
      if (m.s !== ws.pingAt || !Number.isFinite(m.c)) return;
      ws.pingAt = null;
      // The quickest recent round trip gives the best estimate of this phone's clock.
      ws.samples.push({ rtt: arrived - m.s, offset: (m.s + arrived) / 2 - m.c });
      if (ws.samples.length > 15) ws.samples.shift();
      ws.offset = ws.samples.reduce((a, b) => (b.rtt < a.rtt ? b : a)).offset;
      for (const [q, a] of ws.queue.splice(0)) takeBuzz(ws, q, a);
      if (ws.samples.length < 5) ping(ws);
      return;
    }
    if (m.t === 'buzz') {
      if (ws.offset === null) { if (ws.queue.length < 3) ws.queue.push([m, arrived]); }
      else takeBuzz(ws, m, arrived);
      return;
    }
    if (m.t === 'host' && !ws.room) {
      const token = typeof m.token === 'string' && m.token.length >= 20 && m.token.length <= 80 ? m.token : crypto.randomUUID();
      const code = cleanCode(m.code);
      let room = code && rooms.get(code);
      if (!room || room.token !== token) {
        if (rooms.size >= MAX_ROOMS) return send(ws, { t: 'error', msg: 'Too many games are running. Try again later.' });
        // Same code again after a server restart, so the players' link keeps working.
        room = makeRoom(code && !room ? code : newCode(), token);
      }
      ws.room = room; ws.isHost = true; room.hosts.add(ws);
      send(ws, { t: 'hosting', code: room.code, token, addrs: addresses() });
      return broadcast(room);
    }
    if (m.t === 'join' && !ws.room) {
      const room = rooms.get(cleanCode(m.code));
      if (!room) return send(ws, { t: 'nogame' });
      const name = String(m.name || '').replace(/\s+/g, ' ').trim().slice(0, 24);
      const id = String(m.id || '');
      if (!name || !/^[\w-]{16,64}$/.test(id)) return send(ws, { t: 'error', msg: 'Enter your name to join.' });
      let p = room.players.get(id);
      if (!p) {
        if (room.players.size >= MAX_PLAYERS) return send(ws, { t: 'error', msg: 'This game is full.' });
        p = { id }; room.players.set(id, p);
      }
      const taken = new Set([...room.players.values()].filter(o => o !== p && o.name).map(o => o.name.toLowerCase()));
      let unique = name;
      for (let n = 2; taken.has(unique.toLowerCase()); n++) unique = `${name} (${n})`;
      p.name = unique;
      const mine = room.buzzes.find(b => b.id === id); if (mine) mine.name = unique;
      if (p.ws && p.ws !== ws) { send(p.ws, { t: 'replaced' }); p.ws.room = p.ws.player = null; p.ws.close(); }
      p.ws = ws; ws.room = room; ws.player = p;
      return soon(room);
    }
    if (!ws.isHost) return;
    const room = ws.room;
    if (m.t === 'open') { newRound(room); broadcast(room); }
    else if (m.t === 'lock' && room.open) { room.open = false; room.closedAt = now(); broadcast(room); }
    else if (m.t === 'remove') {
      const p = room.players.get(m.id);
      if (!p) return;
      room.players.delete(p.id);
      room.buzzes = room.buzzes.filter(b => b.id !== p.id);
      if (p.ws) { send(p.ws, { t: 'removed' }); p.ws.room = p.ws.player = null; p.ws.close(); }
      broadcast(room);
    }
  });

  ws.on('error', () => {});
  ws.on('close', () => {
    const { room, player } = ws;
    if (!room) return;
    room.hosts.delete(ws);
    if (player && player.ws === ws) player.ws = null;
    soon(room);
  });
});

setInterval(() => {
  for (const ws of wss.clients) {
    if (now() - ws.seen > 12000) ws.terminate(); else ping(ws);
  }
  for (const [code, r] of rooms) {
    if (Date.now() - r.touched > ROOM_IDLE_MS) { clearTimeout(r.timer); clearTimeout(r.batch); rooms.delete(code); }
  }
}, 3000);

function openBrowser(url) {
  const [cmd, args] = process.platform === 'win32' ? ['cmd', ['/c', 'start', '', url]]
    : process.platform === 'darwin' ? ['open', [url]] : ['xdg-open', [url]];
  try { spawn(cmd, args, { stdio: 'ignore', detached: true }).on('error', () => {}).unref(); } catch {}
}
function failed(err) {
  // Port busy: try the next one, unless a port was asked for.
  if (err.code === 'EADDRINUSE' && !process.env.PORT && port < 3020) { port++; return setTimeout(() => server.listen(port, '0.0.0.0'), 50); }
  console.error('Could not start: ' + err.message);
  process.exit(1);
}
server.on('error', failed);
wss.on('error', () => {});
server.on('listening', () => {
  const url = `http://localhost:${port}`;
  console.log(`\n  Team buzzer is running.\n\n  Host screen:  ${url}\n  Players:      ${addresses().map(a => `http://${a}:${port}`).join('  or  ') || 'connect this computer to Wi-Fi first'}\n\n  Keep this window open while you play. Close it to stop.\n`);
  if (globalThis.BUZZER_PAGE && !process.env.NO_BROWSER) openBrowser(url);
});
server.listen(port, '0.0.0.0');
