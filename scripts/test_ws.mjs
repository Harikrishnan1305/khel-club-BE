/**
 * WebSocket (STOMP) smoke test for Khel Club.
 * Run with: node scripts/test_ws.mjs
 *
 * Requires @stomp/stompjs and websocket packages.
 * They are bundled as ES modules — run with Node 18+.
 *
 * Install once (needs network, run from outside sandbox):
 *   npm install @stomp/stompjs websocket
 */

import { Client } from '@stomp/stompjs';
import WebSocket from 'websocket';
const { w3cwebsocket: W3CWebSocket } = WebSocket;

const BASE_HTTP = 'http://localhost:8080';
const BASE_WS   = 'ws://localhost:8080/ws/websocket';

async function req(method, path, token, body) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers['Authorization'] = `Bearer ${token}`;
  const res = await fetch(`${BASE_HTTP}${path}`, {
    method,
    headers,
    body: body ? JSON.stringify(body) : undefined,
  });
  return res.json();
}

// ── 1. Get a token and create + join a room ──────────────────────────────────
await fetch(`${BASE_HTTP}/api/auth/send-otp`, {
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ phone: '9700000091' }),
});

const auth1 = await req('POST', '/api/auth/verify-otp', null, {
  phone: '9700000091',
  code: '482619',
});
const token = auth1.token;
console.log(`Got token for uid=${auth1.user.id}`);

await fetch(`${BASE_HTTP}/api/auth/send-otp`, {
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ phone: '9700000092' }),
});
const auth2 = await req('POST', '/api/auth/verify-otp', null, {
  phone: '9700000092',
  code: '482619',
});
const token2 = auth2.token;

const room = await req('POST', '/api/rooms', token, { game: 'CHESS', maxPlayers: 2 });
const CODE = room.code;
console.log(`Room created: code=${CODE}`);

await req('POST', '/api/rooms/join', token2, { code: CODE });
console.log(`U2 joined room`);

// ── 2. Connect U2 over STOMP and subscribe to room topic ────────────────────
let received = null;
const client = new Client({
  webSocketFactory: () => new W3CWebSocket(BASE_WS),
  connectHeaders: {
    Authorization: `Bearer ${token2}`,
  },
  debug: () => {},
  reconnectDelay: 0,
  onConnect: (frame) => {
    console.log(`STOMP connected: ${frame.command}`);

    client.subscribe(`/topic/rooms/${CODE}`, (msg) => {
      received = JSON.parse(msg.body);
      console.log(`Received broadcast: status=${received.status} players=${received.players.length}`);
      client.deactivate();
    });

    // 3. Trigger a room update from U1 (mark ready → broadcast fires)
    setTimeout(async () => {
      await req('POST', `/api/rooms/${CODE}/ready`, token2, { ready: true });
      console.log('Sent ready=true via REST');
    }, 500);
  },
  onStompError: (frame) => {
    console.error('STOMP error:', frame.headers?.message);
    client.deactivate();
  },
});

client.activate();

// Wait up to 5s for broadcast
await new Promise((resolve) => {
  const tid = setTimeout(() => {
    console.error('TIMEOUT waiting for broadcast');
    client.deactivate();
    resolve();
  }, 5000);
  const iid = setInterval(() => {
    if (received !== null) {
      clearTimeout(tid);
      clearInterval(iid);
      resolve();
    }
  }, 100);
});

if (received) {
  console.log(`\n✓ STOMP broadcast received`);
  console.log(`  code=${received.code} status=${received.status} players=${received.players.length}`);
  const u2 = received.players.find((p) => p.userId === auth2.user.id);
  console.log(`  U2 ready=${u2?.ready}`);
} else {
  console.error(`\n✗ No broadcast received within 5s`);
  process.exit(1);
}
