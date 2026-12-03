#!/usr/bin/env node
'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const root = path.resolve(__dirname, '..');
const baseline = JSON.parse(fs.readFileSync(path.join(root, 'docs/UPSTREAM_SOURCE_BASELINES.json'), 'utf8'));
const token = process.env.GITHUB_TOKEN || process.env.GH_TOKEN || '';
function run(command, args) { return execFileSync(command, args, { encoding: 'utf8', stdio: ['ignore','pipe','pipe'], timeout: 90000 }).trim(); }
function latestCommit(source) { const output = run('git', ['ls-remote', `https://github.com/${source.repository}.git`, source.ref]); const line = output.split(/\r?\n/).find((entry) => entry.trim()); if (!line) throw new Error(`No ref found for ${source.repository} ${source.ref}`); return line.split(/\s+/)[0]; }
function latestReleaseInfo(source) {
  if (source.mavenMetadataUrl) {
    const xml = run('curl', ['-fsSL', source.mavenMetadataUrl]);
    const match = xml.match(new RegExp('<(?:release|latest)>([^<]+)</(?:release|latest)>'));
    return { tag: match ? `maven:${match[1]}` : null, assetDigests: {} };
  }
  const url = `https://api.github.com/repos/${source.repository}/releases?per_page=100`;
  const args = ['-fsSL','-H','Accept: application/vnd.github+json','-H','X-GitHub-Api-Version: 2022-11-28'];
  if (token) args.push('-H', `Authorization: Bearer ${token}`);
  const releases = JSON.parse(run('curl', [...args,url]));
  const release = Array.isArray(releases)
    ? (source.releasePrefix ? releases.find((item) => String(item.tag_name || '').startsWith(source.releasePrefix)) : releases[0])
    : null;
  if (!release) return { tag: null, assetDigests: {} };
  const assetDigests = {};
  for (const [abi, assetName] of Object.entries(source.assetNames || {})) {
    const asset = (release.assets || []).find((item) => item.name === assetName);
    assetDigests[abi] = asset?.digest ? String(asset.digest).replace(/^sha256:/, '') : null;
  }
  return { tag: release.tag_name || null, assetDigests };
}
const rows = [];
for (const source of baseline.sources) {
  const row={...source,currentSha:null,currentRelease:null,currentAssetDigests:{},state:'unchanged',errors:[]};
  try{row.currentSha=latestCommit(source);}catch(e){row.errors.push(`branch: ${e.message}`);}
  try{const release=latestReleaseInfo(source); row.currentRelease=release.tag; row.currentAssetDigests=release.assetDigests;}catch(e){row.errors.push(`release: ${e.message}`);}
  row.shaChanged=!!row.currentSha && row.currentSha!==source.pinnedSha;
  row.releaseChanged=row.currentRelease!==source.latestRelease;
  row.assetDigestChanges=[];
  for(const [abi, expected] of Object.entries(source.assetDigests || {})){
    const actual=row.currentAssetDigests[abi] || null;
    if(actual !== expected) row.assetDigestChanges.push({abi,expected,actual});
  }
  if(row.errors.length)row.state='review-error';
  else if(row.shaChanged||row.releaseChanged||row.assetDigestChanges.length)row.state='upstream-changed';
  rows.push(row);
}
const changed=rows.some(r=>r.state!=='unchanged'); const date=new Date().toISOString().slice(0,10);
const lines=[`# 월간 원천 호환성 점검 — ${date}`,'',`- 기준 스냅샷: ${baseline.reviewedAt}`,'- 이 보고서는 변경 감지 결과이며 자동 병합이나 자동 배포를 의미하지 않는다.','','| 원천 | 기준 SHA | 현재 SHA | 기준 릴리즈 | 최신 릴리즈 | 자산 digest 변경 | 결과 |','|---|---|---|---|---|---|---|'];
for(const r of rows)lines.push(`| ${r.name} | ${(r.pinnedSha||'').slice(0,12)} | ${(r.currentSha||'조회 실패').slice(0,12)} | ${r.latestRelease||'없음'} | ${r.currentRelease||'없음'} | ${r.assetDigestChanges.length ? r.assetDigestChanges.map(x=>x.abi).join(', ') : '없음'} | ${r.state} |`);
lines.push('','## 원천별 상세',''); for(const r of rows){lines.push(`### ${r.name}`,'',`- 저장소: https://github.com/${r.repository}`,`- 기준: ${r.pinnedSha} (${r.ref})`,`- 현재: ${r.currentSha||'조회 실패'}`,`- 기준 릴리즈: ${r.latestRelease||'없음'}`,`- 최신 릴리즈: ${r.currentRelease||'없음'}`,`- 감지: ${r.state}`); if(r.currentSha&&r.currentSha!==r.pinnedSha)lines.push(`- 비교: https://github.com/${r.repository}/compare/${r.pinnedSha}...${r.currentSha}`); if(r.assetDigestChanges.length)lines.push(`- Asset digest 변경: ${JSON.stringify(r.assetDigestChanges)}`); if(r.errors.length)lines.push(`- 오류: ${r.errors.join(' / ')}`); lines.push('');}
lines.push('## 필수 수동 검토','','- [ ] 변경 파일을 source map 및 기능별로 매핑','- [ ] License/security/ABI/package signature/digest 확인','- [ ] Maglev 기존 기능 영향과 회귀 위험 분석','- [ ] Port / Defer / Reject 결정 및 한국어 근거 기록','- [ ] 단위·계약·통합·에뮬레이터 테스트 추가','- [ ] 통과한 변경만 별도 커밋/PR로 반영','- [ ] 검토 완료 후 UPSTREAM_SOURCE_BASELINES.json 기준 갱신','');
const report=lines.join('\n'); fs.writeFileSync(path.join(root,'upstream-review.md'),report); fs.writeFileSync(path.join(root,'upstream-review.json'),JSON.stringify({date,baseline:baseline.reviewedAt,changed,rows},null,2)+'\n'); if(process.env.GITHUB_STEP_SUMMARY)fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY,report+'\n'); if(process.env.GITHUB_OUTPUT)fs.appendFileSync(process.env.GITHUB_OUTPUT,`changed=${changed?'true':'false'}\n`); console.log(report);
