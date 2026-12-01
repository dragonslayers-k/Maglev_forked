import React, { useEffect, useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { spacing } from '../../constants/theme';
import { formatBytes } from '../../constants/format';
import { Button, Sheet } from '../ui';

export interface DeleteSheetProps {
  visible: boolean;
  count: number;
  /** Bytes on disk for the selected transfers, shown before files are deleted. */
  bytes: number;
  onClose: () => void;
  /** `false` removes from the list and keeps the files (undoable). `true` deletes the files. */
  onConfirm: (deleteFiles: boolean) => void;
}

/** Remove keeps files and acts at once (the screen offers Undo). Deleting files asks again, with the size. */
export function DeleteSheet({ visible, count, bytes, onClose, onConfirm }: DeleteSheetProps) {
  const [confirming, setConfirming] = useState(false);
  useEffect(() => {
    if (!visible) setConfirming(false);
  }, [visible]);

  const noun = count === 1 ? '전송 항목 1개' : `전송 항목 ${count}개`;
  const size = bytes > 0 ? formatBytes(bytes) : null;

  if (confirming) {
    return (
      <Sheet
        visible={visible}
        onClose={onClose}
        title={`${noun} 및 파일을 삭제하시겠습니까?`}
        subtitle={size ? `${size}를 기기에서 영구 삭제합니다.` : '다운로드한 파일을 영구 삭제합니다.'}
      >
        <View style={styles.stack}>
          <Button label={size ? `${size} 삭제` : '파일 삭제'} variant="danger" icon="trash" fullWidth onPress={() => onConfirm(true)} />
          <Button label="취소" variant="ghost" fullWidth onPress={onClose} />
        </View>
      </Sheet>
    );
  }

  return (
    <Sheet visible={visible} onClose={onClose} title={`${noun}을(를) 목록에서 삭제하시겠습니까?`} subtitle="다운로드한 파일은 기기에 보관하거나 함께 삭제할 수 있습니다.">
      <View style={styles.stack}>
        <Button label="목록에서 삭제 (파일 유지)" variant="secondary" fullWidth onPress={() => onConfirm(false)} />
        <Button label="항목 및 파일 삭제" variant="danger" icon="trash" fullWidth onPress={() => setConfirming(true)} />
        <Button label="Cancel" variant="ghost" fullWidth onPress={onClose} />
      </View>
    </Sheet>
  );
}

const styles = StyleSheet.create({ stack: { gap: spacing.sm } });
