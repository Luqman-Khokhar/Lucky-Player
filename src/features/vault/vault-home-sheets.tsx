import { StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { BottomSheet } from '@/components/ui/bottom-sheet';
import { Button } from '@/components/ui/button';
import { Spacing } from '@/constants/theme';
import { formatCount } from '@/utils/format';
import type { Original } from '@modules/vault';

type OriginalsSheetProps = {
  open: boolean;
  removable: Original[];
  fixed: Original[];
  onRemove: () => void;
  onKeep: () => void;
};

export function OriginalsSheet({ open, removable, fixed, onRemove, onKeep }: OriginalsSheetProps) {
  return (
    <BottomSheet open={open} title="Originals" onClose={onKeep}>
      <View style={styles.body}>
        {removable.length > 0 ? (
          <ThemedText type="small">
            The vault copies are verified. Remove {formatCount(removable.length, 'original')} from the phone so they are no
            longer visible outside the vault? Android asks you to confirm.
          </ThemedText>
        ) : null}
        {fixed.length > 0 ? (
          <ThemedText type="small" themeColor="warning">
            This app cannot remove {formatCount(fixed.length, 'original')}. Delete them yourself in your files app:{' '}
            {fixed.slice(0, 5).map((item) => item.name).join(', ')}
            {fixed.length > 5 ? ` and ${fixed.length - 5} more` : ''}.
          </ThemedText>
        ) : null}
        {removable.length > 0 ? <Button label="Remove originals" variant="danger" icon="delete" onPress={onRemove} /> : null}
        <Button label={removable.length > 0 ? 'Keep originals' : 'OK'} variant="secondary" onPress={onKeep} />
      </View>
    </BottomSheet>
  );
}

type DeleteSheetProps = { open: boolean; count: number; onConfirm: () => void; onClose: () => void };

export function DeleteSheet({ open, count, onConfirm, onClose }: DeleteSheetProps) {
  return (
    <BottomSheet open={open} title="Delete permanently?" onClose={onClose}>
      <View style={styles.body}>
        <ThemedText type="small">
          {formatCount(count, 'file')} will be erased from the vault without being saved to your phone. This cannot be undone.
        </ThemedText>
        <Button label="Delete permanently" variant="danger" icon="delete_forever" onPress={onConfirm} />
        <Button label="Cancel" variant="secondary" onPress={onClose} />
      </View>
    </BottomSheet>
  );
}

const styles = StyleSheet.create({
  body: {
    gap: Spacing.three,
    padding: Spacing.four,
  },
});
