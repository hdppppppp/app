import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { writeFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { createRequire } from 'node:module';

// 只使用本次 CI 的内存密钥与合成身份，禁止把此回环样例部署为业务服务。
const native = createRequire(import.meta.url)(process.env.TIDE_NOISE_NODE);
const privateKey = native.generatePrivateKey();
const publicKey = native.publicKey(privateKey);
const keyId = createHash('sha256').update(publicKey).digest('base64url');
const sessions = new Map();
let verified = 0;
const server = createServer(async (request, response) => {
  try {
    let data = '';
    for await (const chunk of request) { data += chunk; assert(data.length <= 32 * 1024 * 1024); }
    let output;
    if (request.url === '/verified') output = { verified };
    else if (request.url === '/api/app/v1/transport/config') output = { version: 1, mode: 'required', noise: {
      version: 1, suite: 'Noise_NK_25519_ChaChaPoly_SHA256', publicKey: publicKey.toString('base64url'), keyId, sessionTtlMs: 1800000,
    } };
    else if (request.url === '/api/app/v1/transport/noise/handshake') {
      const hello = JSON.parse(data);
      assert.equal(hello.keyId, keyId);
      const accepted = native.serverAccept(privateKey, Buffer.from(hello.hello, 'base64url'));
      const session = randomUUID();
      sessions.set(session, accepted.handle);
      output = { session, reply: accepted.reply.toString('base64url'), expires: Date.now() + 1800000 };
    } else if (request.url === '/api/app/v1/transport/noise') {
      const wire = JSON.parse(data);
      const handle = sessions.get(wire.session);
      assert(handle);
      const inner = JSON.parse(native.open(handle, wire.seq, Buffer.from(wire.packet, 'base64url')));
      assert.equal(inner.client, 'app');
      assert.equal(inner.url, '/api/app/v1/interop');
      assert.equal(inner.authorization, 'Bearer synthetic-noise-test');
      const body = Buffer.from(JSON.stringify({ success: true, bytes: inner.body ? Buffer.from(inner.body, 'base64url').length : 0 })).toString('base64url');
      const reply = { v: 1, client: 'app', id: inner.id, status: 200, contentType: 'application/json', body };
      output = { session: wire.session, seq: wire.seq, packet: native.seal(handle, wire.seq, Buffer.from(JSON.stringify(reply))).toString('base64url') };
      response.setHeader('content-type', 'application/vnd.tide.noise+json');
      verified++;
    } else { response.writeHead(404).end(); return; }
    response.end(JSON.stringify(output));
  } catch { response.writeHead(400).end('functional interoperability failed'); }
});
server.listen(0, '127.0.0.1', async () => { await writeFile(process.argv[2], String(server.address().port)); });
