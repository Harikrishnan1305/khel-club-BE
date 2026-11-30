/**
 * STOMP WebSocket test for matchmaking push (/user/queue/matchmaking).
 * Usage: node scripts/test_mm_ws.mjs
 * Node 18+, no extra packages needed (uses native WebSocket).
 */

const BASE_HTTP = 'http://localhost:8080';
const BASE_WS   = 'ws://localhost:8080/ws';

async function req(method, path, token, body) {
  const h = { 'Content-Type': 'application/json' };
  if (token) h['Authorization'] = `Bearer ${token}`;
  const res = await fetch(`${BASE_HTTP}${path}`, {
    method, headers: h,
    body: body ? JSON.stringify(body) : undefined,
  });
  return res.json();
}

async function run() {
  const rnd = Math.floor(10000000 + Math.random() * 90000000);
  const ph1 = `85${rnd}`, ph2 = `86${rnd}`;

  await fetch(`${BASE_HTTP}/api/auth/send-otp`, { method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify({phone:ph1}) });
  const a1 = await req('POST', '/api/auth/verify-otp', null, {phone:ph1, code:'482619'});
  await fetch(`${BASE_HTTP}/api/auth/send-otp`, { method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify({phone:ph2}) });
  const a2 = await req('POST', '/api/auth/verify-otp', null, {phone:ph2, code:'482619'});
  console.log(`Tokens: u1=${a1.user.id} u2=${a2.user.id}`);

  // U2 connects to STOMP and subscribes before entering queue
  const ws = new WebSocket(BASE_WS);
  let matchReceived = null;

  await new Promise((resolve, reject) => {
    const timeout = setTimeout(() => reject(new Error('WS connect timeout')), 10000);
    ws.onopen = () => {
      ws.send(['CONNECT', 'accept-version:1.2,1.1,1.0', `Authorization:Bearer ${a2.token}`, '', '\0'].join('\n'));
    };
    ws.onmessage = async (ev) => {
      const msg = ev.data.toString();
      if (msg.startsWith('CONNECTED')) {
        console.log('STOMP CONNECTED');
        // Subscribe to personal matchmaking queue
        ws.send(['SUBSCRIBE', 'id:sub-mm', 'destination:/user/queue/matchmaking', '', '\0'].join('\n'));
        console.log('Subscribed to /user/queue/matchmaking');

        // Both users join the queue
        await req('POST', '/api/matchmaking/join', a1.token, {game:'LUDO', players:2});
        await req('POST', '/api/matchmaking/join', a2.token, {game:'LUDO', players:2});
        console.log('Both users joined LUDO 2p queue');

        clearTimeout(timeout);
        resolve();
      } else if (msg.startsWith('MESSAGE')) {
        const nullIdx = msg.indexOf('\0');
        const bodyStart = msg.indexOf('\n\n');
        if (bodyStart !== -1) {
          const body = msg.substring(bodyStart + 2, nullIdx !== -1 ? nullIdx : undefined).trim();
          try {
            matchReceived = JSON.parse(body);
            console.log('STOMP push received:', matchReceived);
            ws.close();
          } catch(e) {
            console.error('JSON parse error:', e, body);
          }
        }
      } else if (msg.startsWith('ERROR')) {
        console.error('STOMP ERROR:', msg);
      }
    };
    ws.onerror = err => { clearTimeout(timeout); reject(err); };
  });

  // Wait up to 8s for the MATCHED push
  await new Promise(resolve => {
    const tid = setTimeout(() => { console.error('TIMEOUT: no MATCHED push received'); resolve(); }, 8000);
    const iid = setInterval(() => {
      if (matchReceived !== null) { clearTimeout(tid); clearInterval(iid); resolve(); }
    }, 200);
  });

  if (matchReceived && matchReceived.state === 'MATCHED') {
    console.log(`\n✓ STOMP matchmaking push verified! roomCode=${matchReceived.roomCode}`);
    process.exit(0);
  } else {
    console.error('\n✗ MATCHED push not received in time');
    process.exit(1);
  }
}

run().catch(err => { console.error(err); process.exit(1); });
