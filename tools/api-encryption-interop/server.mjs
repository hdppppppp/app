import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { writeFile } from 'node:fs/promises';
import { CompactEncrypt, base64url, calculateJwkThumbprint, compactDecrypt, exportJWK, generateKeyPair } from 'jose';

// 只绑定回环地址，私钥只存在本次 CI 内存；样例身份完全合成，不读取应用配置或生产数据。
const { privateKey, publicKey } = await generateKeyPair('RSA-OAEP-256', { modulusLength: 3072 });
const jwk = await exportJWK(publicKey);
const kid = await calculateJwkThumbprint(jwk);
const seen = new Set();
const rejectedModes = new Set();
let unexpected = 0;
let avatars = 0;
const server = createServer(async (request, response) => {
  try {
    if (request.url === '/verified') {
      response.setHeader('content-type', 'application/json');
      response.end(JSON.stringify({ verified: seen.size, rejectedModes: rejectedModes.size, unexpected, avatars }));
      return;
    }
    const config = /^\/(?:(off|optional)\/)?api\/app\/v1\/transport\/config$/.exec(request.url);
    if (config || request.url === '/api/avatars/test.webp') {
      assert.equal(request.method, 'GET');
      assert.equal(request.headers.authorization, undefined);
      for await (const chunk of request) assert.equal(chunk.length, 0);
      if (!config) {
        avatars++;
        response.end(Buffer.of(1));
        return;
      }
      if (config[1]) rejectedModes.add(config[1]);
      response.setHeader('content-type', 'application/json');
      response.end(JSON.stringify({ version: 1, mode: config[1] ?? 'required', key: { ...jwk, kid, alg: 'RSA-OAEP-256' } }));
      return;
    }
    assert.equal(request.url, '/api/app/v1/transport');
    assert.equal(request.headers.authorization, undefined);
    const chunks = [];
    let size = 0;
    for await (const chunk of request) {
      size += chunk.length;
      assert.ok(size < 65536);
      chunks.push(chunk);
    }
    const { plaintext } = await compactDecrypt(Buffer.concat(chunks).toString(), privateKey, {
      keyManagementAlgorithms: ['RSA-OAEP-256'], contentEncryptionAlgorithms: ['A256GCM'],
    });
    const message = JSON.parse(new TextDecoder().decode(plaintext));
    assert.equal(message.client, 'app');
    assert.equal(message.method, 'POST');
    assert.equal(message.url, '/api/app/v1/auth/login');
    assert.equal(message.authorization, 'Bearer synthetic-interop-token');
    assert.equal(JSON.parse(Buffer.from(message.body, 'base64url')).identifier, 'synthetic-user');
    assert.ok(!seen.has(message.id));
    seen.add(message.id);
    const body = base64url.encode(JSON.stringify({ message: '跨语言互通完成' }));
    const encrypted = await new CompactEncrypt(new TextEncoder().encode(JSON.stringify({
      v: 1, client: 'app', id: message.id, status: 401, contentType: 'application/json', body,
    }))).setProtectedHeader({ alg: 'dir', enc: 'A256GCM', typ: 'tide-api+jwe', kid: message.id })
      .encrypt(base64url.decode(message.responseKey));
    response.setHeader('content-type', 'application/jose');
    response.end(encrypted);
  } catch {
    unexpected++;
    response.statusCode = 400;
    response.end('互通样例不符合协议');
  }
});
server.listen(0, '127.0.0.1', async () => {
  await writeFile(process.argv[2], String(server.address().port), { flag: 'wx' });
});
