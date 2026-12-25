import { createHash } from 'node:crypto';
import { mkdir, readFile, rename, writeFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const lock = JSON.parse(await readFile(resolve(root, 'rust/transport.lock.json'), 'utf8'));
if (lock.version !== 1 || lock.repository !== 'hdppppppp/crypto' || typeof lock.source !== 'string' ||
    !/^[a-f0-9]{40}$/.test(lock.source) || !Number.isSafeInteger(lock.run) || lock.run < 1 || !lock.files) {
  throw new Error('加密产物锁无效');
}
const app = true;
const host = process.platform === 'win32' && process.arch === 'x64' ? 'win32-x64-msvc'
  : process.platform === 'linux' && process.arch === 'x64' ? 'linux-x64-gnu' : undefined;
const selected = app ? {
  'THIRD_PARTY_NOTICES.txt': 'shared/src/main/assets/tide-crypto-licenses/THIRD_PARTY_NOTICES.txt',
  'android-arm64-v8a-libtide_transport.so': 'shared/src/main/jniLibs/arm64-v8a/libtide_transport.so',
  'android-armeabi-v7a-libtide_transport.so': 'shared/src/main/jniLibs/armeabi-v7a/libtide_transport.so',
  'android-x86_64-libtide_transport.so': 'shared/src/main/jniLibs/x86_64/libtide_transport.so',
  'NoiseNative.kt': 'shared/src/main/kotlin/com/tideengine/mobile/api/NoiseNative.kt',
  ...(host === 'linux-x64-gnu' ? {
    'host-linux-x64-libtide_transport.so': 'rust/artifacts/host/libtide_transport.so',
    'tide-transport-linux-x64-gnu.node': 'rust/artifacts/host/tide-transport-linux-x64-gnu.node',
  } : {}),
} : { 'THIRD_PARTY_NOTICES.txt': 'server/assets/tide-transport/THIRD_PARTY_NOTICES.txt',
...Object.fromEntries((process.argv.includes('--all') ? ['linux-x64-gnu', 'win32-x64-msvc'] : [host]).map(platform => {
  if (!platform) throw new Error('当前平台没有经过验证的加密产物');
  return [`tide-transport-${platform}.node`, `server/assets/tide-transport/tide-transport-${platform}.node`];
})) };

function matches(content, entry) {
  return content.length === entry.bytes && createHash('sha256').update(content).digest('hex') === entry.sha256;
}

/** 下载地址固定到独立仓库与完整提交，无 token、重定向凭据或运行时网络加载。 */
async function download(name, entry) {
  const url = `https://github.com/hdppppppp/crypto/releases/download/crypto-${lock.source}/${name}`;
  for (let attempt = 0; attempt < 3; attempt++) {
    try {
      const response = await fetch(url, { signal: AbortSignal.timeout(60000) });
      const origin = new URL(response.url);
      if (!response.ok || origin.protocol !== 'https:' || !['github.com', 'release-assets.githubusercontent.com'].includes(origin.hostname) || !response.body) {
        throw new Error('固定版本加密产物暂不可用');
      }
      const chunks = [];
      let size = 0;
      for await (const chunk of response.body) {
        size += chunk.length;
        if (size > entry.bytes) throw new Error('加密产物超过锁定大小');
        chunks.push(chunk);
      }
      const content = Buffer.concat(chunks);
      if (!matches(content, entry)) throw new Error('加密产物摘要不匹配');
      return content;
    } catch (error) { if (attempt === 2) throw error; }
  }
}

for (const [name, destination] of Object.entries(selected)) {
  const entry = lock.files[name];
  if (!entry || !/^[a-f0-9]{64}$/.test(entry.sha256) || !Number.isSafeInteger(entry.bytes) || entry.bytes < 1 || entry.bytes > 8 * 1024 * 1024) {
    throw new Error('加密产物锁缺少有效文件记录');
  }
  const path = resolve(root, destination);
  const existing = await readFile(path).catch(() => undefined);
  if (existing && matches(existing, entry)) continue;
  const content = await download(name, entry);
  await mkdir(dirname(path), { recursive: true });
  const temporary = path + `.pending-${process.pid}`;
  await writeFile(temporary, content, { mode: 0o600 });
  await rename(temporary, path);
}
console.log('独立加密仓库产物已按源码提交、大小与 SHA-256 校验');
