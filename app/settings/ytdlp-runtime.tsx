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
  const [preparing, setPreparing] = useState(false);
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

  const prepareHelpers = useCallback(async () => {
    if (preparing) return;
    setPreparing(true);
    setMessage(null);
    setError(null);
    try {
      const result = await maglevEngine.prepareYtDlpRuntimePackages();
      if (!result.ok) {
        setError(result.message || 'YTDLnis 보조 런타임 준비에 실패했습니다.');
      } else {
        setMessage(result.message || '설치된 보조 런타임 페이로드 준비를 완료했습니다.');
        setRuntimePackages(result);
      }
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'YTDLnis 보조 런타임 준비에 실패했습니다.');
    } finally {
      setPreparing(false);
      await refresh();
    }
  }, [preparing, refresh]);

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
              ? `${item.version || '버전 미확인'} · ${item.payloadExtracted ? '앱 내부 페이로드 준비됨' : item.payloadPresent ? '추출 대기' : '페이로드 누락'}`
              : '보조 패키지 APK 설치 안 됨'}
          />
        ))}
        {!runtimePackages && !packageError ? <ListRow title="패키지 상태" subtitle="확인 중…" /> : null}
        {packageError ? <ListRow title="패키지 상태 오류" subtitle={packageError} /> : null}
      </Card>
      <Caption>
        현재 ABI: {runtimePackages?.abi || '확인 중'} · 현재 추출기: {runtimePackages?.activeExtractor || '확인 중'}
      </Caption>
      <Button
        label={preparing ? '보조 런타임 준비 중…' : '설치된 YTDLnis 런타임 준비'}
        variant="primary"
        loading={preparing}
        disabled={loading || updating !== null || preparing}
        onPress={() => void prepareHelpers()}
        fullWidth
      />
      <Caption tone="warning">
        이 작업은 이미 설치된 공식 helper APK의 Python·FFmpeg 등 페이로드를 앱 내부 저장소로 안전하게 추출합니다. helper APK 설치/업데이트는 하지 않으며, 실제 Python·yt-dlp 실행 검증 전까지 다운로드 엔진은 기존 추출기를 계속 사용합니다.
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
        필수 Python·FFmpeg 페이로드 준비 여부: {runtimePackages?.requiredPackagesPrepared ? '준비됨' : '미준비'} · 실제 실행 검증: {runtimePackages?.executionReady ? '통과' : '미실시'}
      </Caption>
    </SettingsPage>
  );
}
