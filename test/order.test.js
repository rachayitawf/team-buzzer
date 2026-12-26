// 100 players on connections with different, jittery delays must be ranked by when they pressed.
const { spawn } = require('child_process');
const assert = require('assert');
const { performance } = require('perf_hooks');
const WebSocket = require('ws');
const PORT = process.env.TEST_PORT || 3987, N = Number(process.env.PLAYERS) || 100, GAP = 40;
const srv = process.argv[2]
  ? spawn(process.argv[2], [], { env: { ...process.env, PORT, NO_BROWSER: '1' } }) // a packaged build
  : spawn('node', [require('path').join(__dirname, '..', 'server.js')], { env: { ...process.env, PORT } });
const wait = ms => new Promise(r => setTimeout(r, ms));
const shuffle = a => a.map(v => [Math.random(), v]).sort((x, y) => x[0] - y[0]).map(v => v[1]);

function client(delay, first) {
  const ws = new WebSocket(`ws://localhost:${PORT}`), skew = Math.random() * 1e6;
  const c = { ws, last: null, clock: () => performance.now() + skew };
  const lag = () => delay + Math.random() * delay * 0.2;
  c.send = m => setTimeout(() => ws.readyState === 1 && ws.send(JSON.stringify(m)), lag());
  ws.on('open', () => c.send(first));
  ws.on('message', d => setTimeout(() => {
    const m = JSON.parse(d);
    if (m.t === 'ping') c.send({ t: 'pong', s: m.s, c: c.clock() }); else { c.last = m; if (m.code) c.code = m.code; }
  }, lag()));
  return c;
}
(async () => {
  await wait(700);
  const host = client(1, { t: 'host' });
  await wait(300);
  const players = Array.from({ length: N }, (_, i) =>
    client(5 + Math.random() * 345, { t: 'join', code: host.code, name: 'P' + i, id: 'player-id-000000' + i }));
  await wait(5000);
  assert.equal(host.last.players.length, N);

  players[0].send({ t: 'buzz', at: players[0].clock(), round: host.last.round });
  await wait(700);
  assert.equal(host.last.list.length, 0, 'locked buzz is ignored');

  for (let r = 0; r < 3; r++) {
    host.send({ t: 'open' });
    await wait(2000);
    const order = shuffle(players.map((_, i) => i));
    const real = [];
    for (const i of order) {
      const p = players[i]; real.push(['P' + i, performance.now()]);
      const m = { t: 'buzz', at: p.clock(), round: host.last.round };
      p.send(m); p.send(m); // a double press counts once
      await wait(GAP);
    }
    await wait(1800);
    assert.deepEqual(host.last.list.map(b => b.name), real.map(b => b[0]));
    console.log(`round ${r + 1}: ${N} buzzes ${GAP} ms apart, all in the right order`);
  }
  players[0].send({ t: 'open' });
  const round = host.last.round; await wait(500);
  assert.equal(host.last.round, round, 'players cannot control the game');
  console.log('ok');
})().catch(e => { console.error(e.message); process.exitCode = 1; }).finally(() => { srv.kill(); setTimeout(() => process.exit(), 100); });
