#!/usr/bin/env node
const fs = require('node:fs');
const path = require('node:path');

const root = process.cwd();
const config = JSON.parse(fs.readFileSync(path.join(root, 'app.json'), 'utf8'));
const expected = config.expo?.android?.package ?? config.android?.package;
if (!expected) {
  console.error('Maestro contract: Android package is missing from app.json');
  process.exit(1);
}

const base = path.join(root, '.maestro');
const yamlFiles = [];
function walk(dir) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walk(full);
    else if (/\.ya?ml$/i.test(entry.name)) yamlFiles.push(full);
  }
}
walk(base);

const errors = [];
const names = new Map();
let topLevelFlows = 0;
for (const file of yamlFiles) {
  const relative = path.relative(root, file).split(path.sep).join('/');
  const text = fs.readFileSync(file, 'utf8');
  const ids = [...text.matchAll(/^appId:\s*([^\s#]+)\s*$/gm)].map(m => m[1]);
  if (ids.length !== 1) {
    errors.push(relative + ': expected exactly one appId, found ' + ids.length);
  } else if (ids[0] !== expected) {
    errors.push(relative + ': appId ' + ids[0] + ' does not match app.json package ' + expected);
  }

  if (!relative.startsWith('.maestro/subflows/')) {
    topLevelFlows += 1;
    const match = /^name:\s*([^\s#]+)\s*$/m.exec(text);
    if (!match) errors.push(relative + ': top-level Maestro flow is missing name:');
    else if (names.has(match[1])) errors.push(relative + ': duplicate flow name "' + match[1] + '" (also ' + names.get(match[1]) + ')');
    else names.set(match[1], relative);
  }
}
if (topLevelFlows < 18) errors.push('Expected at least 18 named end-to-end flows, found ' + topLevelFlows);

const flowContracts = [
  ['.maestro/transfers-detail.yaml', 'Go back|뒤로', 'torrent detail must use the explicit in-app back control'],
  ['.maestro/browser-detect.yaml', '다운로드 시작|Start', 'browser file sheet must use its actual Start label'],
  ['.maestro/browser-detect.yaml', '선택 항목 삭제|Delete selected', 'browser download cleanup must use the localized bulk action'],
  ['.maestro/browser-clear.yaml', '목록에서 제거', 'found-file removal must match the copy contract'],
  ['.maestro/browser-blocking.yaml', '더보기|More', 'browser menu selector must include its Korean accessibility label'],
  ['.maestro/browser-blocking.yaml', '닫기|Close', 'current-page sheet must close with its actual close control; it has no Settings row'],
  ['.maestro/transfers-filters.yaml', '정렬 기준|Sort by', 'sort sheet title must be bilingual and match the actual localized title'],
  ['.maestro/settings-screens.yaml', '성인 사이트를 ‘사용 안 함’ 목록에 표시|Show adult sites in the disabled list', 'search-source setting assertion must match the actual bilingual label'],
  ['.maestro/settings-screens.yaml', '.*백그라운드에서 새 영상이나 파일을 확인하고 발견하면 알려 드립니다\\\\.', 'Watches assertion must match the YAML-escaped full localized sentence in emulator hierarchy'],
];
for (const [file, selector, message] of flowContracts) {
  const source = fs.readFileSync(path.join(root, file), 'utf8');
  if (!source.includes(selector)) errors.push(file + ': ' + message);
}

const stableIds = [
  ['.maestro/browser-clear.yaml', 'id: "found-clear-list"', 'clear-files flow must use the stable clear button testID'],
  
  ['.maestro/search-filters.yaml', 'id: "search-sort"', 'search sort flow must use the stable sort button testID'],
  
  ['.maestro/search-watch.yaml', 'id: "search-watch"', 'watch flow must use the stable watch button testID'],
];
for (const [file, selector, message] of stableIds) {
  const source = fs.readFileSync(path.join(root, file), 'utf8');
  if (!source.includes(selector)) errors.push(file + ': ' + message);
}

const runner = fs.readFileSync(path.join(root, '.github/scripts/emulator-e2e.sh'), 'utf8');
const timeout = /timeout\s+(\d+)s\s+maestro test \.maestro\//.exec(runner);
if (!timeout || Number(timeout[1]) < 1800) {
  errors.push('.github/scripts/emulator-e2e.sh: full Maestro suite timeout must be at least 1800 seconds');
}

if (errors.length) {
  console.error('Maestro flow contract FAILED:');
  for (const error of errors) console.error(' - ' + error);
  process.exit(1);
}
console.log('Maestro flow contract passed: ' + yamlFiles.length + ' YAML files, ' + topLevelFlows + ' named flows, package ' + expected + ', suite timeout ' + timeout[1] + 's.');
