// STOMP over native WebSocket in Node 22+
const BASE_HTTP = 'http://localhost:8080';
const BASE_WS = 'ws://localhost:8080/ws';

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

async function run() {
  console.log('--- 1. Authenticating test users ---');
  const phone1 = `96${Math.floor(10000000 + Math.random() * 90000000)}`;
  const phone2 = `96${Math.floor(10000000 + Math.random() * 90000000)}`;

  await fetch(`${BASE_HTTP}/api/auth/send-otp`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ phone: phone1 }),
  });
  const auth1 = await req('POST', '/api/auth/verify-otp', null, { phone: phone1, code: '482619' });
  const token1 = auth1.token;

  await fetch(`${BASE_HTTP}/api/auth/send-otp`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ phone: phone2 }),
  });
  const auth2 = await req('POST', '/api/auth/verify-otp', null, { phone: phone2, code: '482619' });
  const token2 = auth2.token;

  console.log('--- 2. Creating room with user 1 ---');
  const room = await req('POST', '/api/rooms', token1, { game: 'CHESS', maxPlayers: 2 });
  const code = room.code;
  console.log('Room created with code:', code);

  console.log('--- 3. Joining room with user 2 ---');
  await req('POST', '/api/rooms/join', token2, { code });
  console.log('User 2 joined room');

  console.log('--- 4. Connecting STOMP client (user 2) ---');
  let receivedBroadcast = null;

  const ws = new WebSocket(BASE_WS);

  await new Promise((resolve, reject) => {
    const timeout = setTimeout(() => reject(new Error('WebSocket connection timeout')), 10000);

    ws.onopen = () => {
      console.log('Native WebSocket connected, sending STOMP CONNECT frame...');
      const connectFrame = [
        'CONNECT',
        'accept-version:1.2,1.1,1.0',
        'heart-beat:10000,10000',
        `Authorization:Bearer ${token2}`,
        '',
        '\0'
      ].join('\n');
      ws.send(connectFrame);
    };

    ws.onmessage = (event) => {
      const msg = event.data.toString();
      if (msg.startsWith('CONNECTED')) {
        console.log('STOMP CONNECTED successfully!');
        const subscribeFrame = [
          'SUBSCRIBE',
          'id:sub-0',
          `destination:/topic/rooms/${code}`,
          '',
          '\0'
        ].join('\n');
        ws.send(subscribeFrame);
        console.log(`Subscribed to /topic/rooms/${code}`);

        setTimeout(async () => {
          console.log('User 2 setting ready=true via REST...');
          await req('POST', `/api/rooms/${code}/ready`, token2, { ready: true });
        }, 500);
      } else if (msg.startsWith('MESSAGE')) {
        console.log('Received STOMP MESSAGE frame!');
        const nullIdx = msg.indexOf('\0');
        const headerBodySplit = msg.indexOf('\n\n');
        if (headerBodySplit !== -1) {
          const bodyStr = msg.substring(headerBodySplit + 2, nullIdx !== -1 ? nullIdx : undefined);
          try {
            receivedBroadcast = JSON.parse(bodyStr.trim());
            console.log('Broadcast JSON parsed:');
            console.log('  code:', receivedBroadcast.code);
            console.log('  status:', receivedBroadcast.status);
            console.log('  players:', receivedBroadcast.players.length);
            const u2 = receivedBroadcast.players.find(p => p.userId === auth2.user.id);
            console.log('  user2 ready:', u2?.ready);
            clearTimeout(timeout);
            ws.close();
            resolve();
          } catch (e) {
            console.error('Error parsing broadcast body:', e, bodyStr);
          }
        }
      } else if (msg.startsWith('ERROR')) {
        console.error('STOMP ERROR received:', msg);
        clearTimeout(timeout);
        reject(new Error(msg));
      }
    };

    ws.onerror = (err) => {
      console.error('WebSocket error:', err);
      clearTimeout(timeout);
      reject(err);
    };
  });

  if (receivedBroadcast && receivedBroadcast.code === code) {
    console.log('\n=== TEST PASSED: WebSocket STOMP broadcast verified successfully! ===');
    process.exit(0);
  } else {
    console.error('\n=== TEST FAILED: Broadcast payload did not match ===');
    process.exit(1);
  }
}

run().catch(err => {
  console.error('Test run failed:', err);
  process.exit(1);
});
