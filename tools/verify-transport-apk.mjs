import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFile, readdir } from 'node:fs/promises';
import { join } from 'node:path';

// 在最终 APK 上核对。依赖可能额外引入未支持的 ABI，打包工具也可能重写已经验证过的原生库。
const sdk = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT;
assert(sdk, '请配置 Android SDK 路径');
const tools = join(sdk, 'build-tools', '36.0.0');
const outputs = 'androidApp/build/outputs';
const directory = join(outputs, 'apk/release');
const packages = (await readdir(directory)).filter(name => name.endsWith('.apk'));
assert.equal(packages.length, 1, '需要唯一的 release APK');
const apk = join(directory, packages[0]);
const badging = execFileSync(join(tools, 'aapt'), ['dump', 'badging', apk], { encoding: 'utf8' });
assert.match(badging, /^package: name='com\.tideengine\.mobile'/m);
assert.doesNotMatch(badging, /^application-debuggable/m, '发布包不得启用调试');
execFileSync(join(tools, 'zipalign'), ['-c', '-P', '16', '4', apk]);
const mapping = await readFile(join(outputs, 'mapping/release/mapping.txt'), 'utf8');
assert.match(mapping, /^com\.tideengine\.mobile\.api\.NoiseNative -> com\.tideengine\.mobile\.api\.NoiseNative:$/m);

const lock = JSON.parse(await readFile('rust/transport.lock.json', 'utf8'));
const entries = execFileSync('unzip', ['-Z1', apk], { encoding: 'utf8' }).split(/\r?\n/);
const abis = [...new Set(entries.filter(file => /^lib\/[^/]+\/[^/]+\.so$/.test(file)).map(file => file.split('/')[1]))];
assert.deepEqual(abis.sort(), ['arm64-v8a', 'armeabi-v7a', 'x86_64']);
function verify(path, name) {
  assert.equal(entries.filter(file => file === path).length, 1, '缺失或重复的文件 ' + name);
  const bytes = execFileSync('unzip', ['-p', apk, path], { maxBuffer: 8 * 1024 * 1024 });
  assert.equal(bytes.length, lock.files[name].bytes, name + ' 长度不符');
  assert.equal(createHash('sha256').update(bytes).digest('hex'), lock.files[name].sha256, name + ' 摘要不符');
}
for (const abi of abis) verify('lib/' + abi + '/libtide_transport.so', 'android-' + abi + '-libtide_transport.so');
verify('assets/tide-crypto-licenses/THIRD_PARTY_NOTICES.txt', 'THIRD_PARTY_NOTICES.txt');
console.log('发布包不可调试，JNI 类名、三种 ABI、原生库摘要、许可及 16 KiB 对齐校验通过');
