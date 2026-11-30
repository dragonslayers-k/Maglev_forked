import React, { useCallback, useEffect, useState } from 'react';
import { maglevEngine, type YtDlpRuntimePackages, type YtDlpRuntimeStatus, type YtDlpUpdateChannel } from 'maglev-engine';
import { Button, ListRow, SectionHeader } from '../../components/ui';
import { Caption, Card, SettingsPage } from '../../components/settings/SettingsParts';
import { FocusAnchor, rowKey } from '../../components/settings/settingsFocus';

const CHANNELS: readonly { value: YtDlpUpdateChannel; label: string }[] = [
  { value: 'stable', label: 'Stable 정식 버전' },
];

export default function YtDlpRuntimeSettings() {
  const [runtime, setRuntime] = useState<YtDlpRuntimeStatus | null>(null);
  const [runtimePackages, setRuntimePackages] = useState<YtDlpRuntimePackages | null>(null);
  const [packageError, setPackageError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [updating, setUpdating] = useState<YtDlpUpdateChannel | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const refresh = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [result, packageResult] = await Promise.all([
        maglevEngine.getYtDlpRuntime(),
        maglevEngine.getYtDlpRuntimePackages(),
      ]);
      if (result.ok) setRuntime(result);
      else setError(result.message || 'yt-dlp 버전을 확인하지 못했습니다.');
      if (packageResult.ok) {
        setRuntimePackages(packageResult);
        setPackageError(null);
      } else {
        setPackageError(packageResult.message || '보조 런타임 패키지 상태를 확인하지 못했습니다.');
      }
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'yt-dlp 버전을 확인하지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  const update = useCallback(async (channel: YtDlpUpdateChannel) => {
    if (updating) return;
    setUpdating(channel);
    setMessage(null);
    setError(null);
    try {
      const result = await maglevEngine.updateYtDlpRuntime(channel);
      if (!result.ok) {
        setError(result.message || 'yt-dlp 업데이트에 실패했습니다.');
      } else {
        setRuntime((current) => current ? { ...current, version: result.version } : current);
        setMessage(result.status === 'ALREADY_UP_TO_DATE'
          ? '선택한 채널은 이미 최신 버전입니다.'
          : 'yt-dlp 실행 파일 업데이트를 완료했습니다.');
      }
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'yt-dlp 업데이트에 실패했습니다.');
    } finally {
      setUpdating(null);
      await refresh();
    }
  }, [refresh, updating]);

  return (
    <SettingsPage title="YouTube 추출기">
      <SectionHeader title="현재 런타임" />
      <Card>
        <ListRow title="yt-dlp 버전" subtitle={loading ? '확인 중…' : runtime?.version || '확인 불가'} />
        <ListRow title="Android 실행 래퍼" subtitle={runtime ? `youtubedl-android ${runtime.wrapperVersion}` : '확인 중…'} />
      </Card>
      <Caption>
        이 화면의 채널 업데이트는 현재 내장 yt-dlp 실행 파일만 갱신합니다. Maglev 앱 APK는 업데이트하지 않습니다.
      </Caption>
      <SectionHeader title="YTDLnis 보조 런타임 패키지" />
      <Card>
        {runtimePackages?.packages.map((item) => (
          <ListRow
            key={item.id}
            title={item.label}
            subtitle={item.installed
              ? `${item.version || '버전 미확인'} · ${item.ready ? '라이브러리 확인' : '실행 파일/페이로드 누락'}`
              : '보조 패키지 APK 설치 안 됨'}
          />
        ))}
        {!runtimePackages && !packageError ? <ListRow title="패키지 상태" subtitle="확인 중…" /> : null}
        {packageError ? <ListRow title="패키지 상태 오류" subtitle={packageError} /> : null}
      </Card>
      <Caption>
        현재 ABI: {runtimePackages?.abi || '확인 중'} · 현재 추출기: {runtimePackages?.activeExtractor || '확인 중'}
      </Caption>
      <Caption tone="warning">
        패키지 목록은 설치 상태 진단용이며, 아직 YTDLnis helper 패키지를 설치/업데이트하거나 현재 추출기에 연결하지 않습니다.
      </Caption>
      <SectionHeader title="업데이트 채널" />
      <Card>
        {CHANNELS.map((channel) => (
          <FocusAnchor anchorKey={rowKey(channel.label)} key={channel.value}>
            <Button
              label={updating === channel.value ? channel.label + ' 확인 중…' : channel.label + ' 업데이트'}
              variant="primary"
              loading={updating === channel.value}
              disabled={loading || updating !== null}
              onPress={() => void update(channel.value)}
              fullWidth
            />
          </FocusAnchor>
        ))}
      </Card>
      {message ? <Caption>{message}</Caption> : null}
      {error ? <Caption tone="warning">{error}</Caption> : null}
      <Button label="버전 다시 확인" variant="ghost" loading={loading} disabled={updating !== null} onPress={() => void refresh()} fullWidth />
      <Caption>
        앱과 모든 원천 런타임은 Stable 정식 릴리즈만 채택합니다. Nightly·Beta·Master·Preview는 설치하거나 자동 업데이트하지 않습니다.
      </Caption>
      <Caption>
        현재 단계에서는 Python·FFmpeg·Node.js·Deno helper 패키지별 업데이트는 아직 별도 관리되지 않습니다. 해당 패키지 관리자는 후속 이식 대상입니다.
      </Caption>
    </SettingsPage>
  );
}
