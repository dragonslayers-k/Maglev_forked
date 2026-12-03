'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.resolve(__dirname, '..');
const baseline = JSON.parse(fs.readFileSync(path.join(root, 'docs/UPSTREAM_SOURCE_BASELINES.json'), 'utf8'));
const monitor = fs.readFileSync(path.join(root, 'scripts/check-upstream-sources.js'), 'utf8');

const byId = new Map(baseline.sources.map((source) => [source.id, source]));
for (const id of ['python-runtime', 'ffmpeg-runtime', 'nodejs-runtime', 'deno-runtime', 'aria2c-runtime']) {
  const source = byId.get(id);
  assert.ok(source, `missing upstream runtime baseline: ${id}`);
  assert.ok(source.releasePrefix, `${id} must have a per-component release prefix`);
  for (const abi of ['arm64-v8a', 'x86_64']) {
    assert.ok(source.assetNames?.[abi], `${id} missing ${abi} helper APK asset name`);
    assert.match(source.assetDigests?.[abi] || '', /^[a-f0-9]{64}$/, `${id} missing pinned ${abi} SHA-256`);
  }
}
const wrapper = byId.get('youtubedl-android');
assert.ok(wrapper?.mavenMetadataUrl, 'youtubedl-android dependency must be monitored via Maven metadata');
assert.equal(wrapper.latestRelease, 'maven:0.18.1');
assert.ok(monitor.includes('source.releasePrefix'), 'release lookup must filter each package tag prefix');
assert.ok(monitor.includes('source.mavenMetadataUrl'), 'Maven Central wrapper updates must be monitored');
assert.ok(monitor.includes('assetDigestChanges'), 'runtime helper APK asset digests must be compared');
console.log('upstream source baselines: ok');
