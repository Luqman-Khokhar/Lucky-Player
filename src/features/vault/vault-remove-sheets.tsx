import { ScrollView, StyleSheet, useWindowDimensions, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { BottomSheet } from '@/components/ui/bottom-sheet';
import { Button } from '@/components/ui/button';
import { Spacing } from '@/constants/theme';
import { SheetAction } from '@/features/audio/sheet-action';
import { formatCount } from '@/utils/format';

import type { Removal } from './use-vault-transfers';

type MoreSheetProps = {
  open: boolean;
  onExport: () => void;
  onDelete: () => void;
  onClose: () => void;
};

/** What is kept apart from "Remove from Vault", so that deleting is not picked by mistake. */
export function MoreSheet({ open, onExport, onDelete, onClose }: MoreSheetProps) {
  return (
    <BottomSheet open={open} title="More" onClose={onClose}>
      <SheetAction icon="download" label="Export" hint="Save a copy and keep it in the vault" onPress={onExport} />
      <SheetAction icon="delete_forever" label="Delete permanently" hint="Erases it from the vault" destructive onPress={onDelete} />
    </BottomSheet>
  );
}

type RemoveSheetProps = { open: boolean; count: number; onConfirm: () => void; onClose: () => void };

export function RemoveSheet({ open, count, onConfirm, onClose }: RemoveSheetProps) {
  return (
    <BottomSheet open={open} title="Remove from Vault?" onClose={onClose}>
      <View style={styles.body}>
        <ThemedText type="small">
          {formatCount(count, 'file')} will be saved to your phone, where other apps can see it, and taken out of the
          vault.
        </ThemedText>
        <ThemedText type="small" themeColor="textSecondary">
          A file already on your phone is not written again. Android only lets this app look through photos, videos,
          music and files it made, so other copies cannot be checked.
        </ThemedText>
        <Button label="Remove from Vault" icon="unarchive" onPress={onConfirm} />
        <Button label="Cancel" variant="secondary" onPress={onClose} />
      </View>
    </BottomSheet>
  );
}

type Row = { name: string; detail: string };

function Group({ title, rows }: { title: string; rows: Row[] }) {
  if (rows.length === 0) return null;
  return (
    <View style={styles.group}>
      <ThemedText type="smallBold" accessibilityRole="header">
        {title} ({rows.length})
      </ThemedText>
      {rows.map((row, position) => (
        <View key={position}>
          <ThemedText type="small">{row.name}</ThemedText>
          <ThemedText type="small" themeColor="textSecondary" selectable>
            {row.detail}
          </ThemedText>
        </View>
      ))}
    </View>
  );
}

/** What happened to every file, with where its copy outside the vault is. */
export function RemovalSheet({ removal, onClose }: { removal: Removal | null; onClose: () => void }) {
  const { height } = useWindowDimensions();

  return (
    <BottomSheet open={removal !== null} title="Remove from Vault" onClose={onClose}>
      {removal ? (
        <>
          <ScrollView style={{ maxHeight: height * 0.55 }} contentContainerStyle={styles.body}>
            <Group
              title="File already exists, kept in the vault"
              rows={removal.existing.map((item) => ({ name: item.name, detail: item.path }))}
            />
            <Group title="Not removed" rows={removal.failed.map((item) => ({ name: item.name, detail: item.message }))} />
            <Group title="Removed from the vault" rows={removal.removed.map((item) => ({ name: item.name, detail: item.path }))} />
            {removal.cancelled ? <ThemedText type="small">Stopped before the rest was removed.</ThemedText> : null}
            {!removal.canCheck ? (
              <ThemedText type="small" themeColor="warning">
                Without full media access, some copies already on your phone may not have been found.
              </ThemedText>
            ) : null}
          </ScrollView>
          <View style={styles.footer}>
            <Button label="OK" variant="secondary" onPress={onClose} />
          </View>
        </>
      ) : null}
    </BottomSheet>
  );
}

const styles = StyleSheet.create({
  body: {
    gap: Spacing.three,
    padding: Spacing.four,
  },
  group: {
    gap: Spacing.two,
  },
  footer: {
    paddingHorizontal: Spacing.four,
    paddingBottom: Spacing.two,
  },
});
