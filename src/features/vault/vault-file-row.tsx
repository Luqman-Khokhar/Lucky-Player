import { Pressable, StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { Icon, type IconName } from '@/components/ui/icon';
import { Radius, Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';
import { formatBytes, formatDate } from '@/utils/format';
import type { VaultFile } from '@modules/vault';

function iconFor(mimeType: string): IconName {
  if (mimeType.startsWith('image/')) return 'image';
  if (mimeType.startsWith('video/')) return 'movie';
  if (mimeType.startsWith('audio/')) return 'music_note';
  return 'description';
}

type VaultFileRowProps = {
  file: VaultFile;
  selected: boolean;
  /** Selection mode is on: taps toggle the row instead of opening it. */
  selecting: boolean;
  onPress: (file: VaultFile) => void;
  onLongPress: (file: VaultFile) => void;
};

export function VaultFileRow({ file, selected, selecting, onPress, onLongPress }: VaultFileRowProps) {
  const theme = useTheme();
  const details = `${formatBytes(file.size)} · ${formatDate(file.addedAt)}`;

  return (
    <Pressable
      accessibilityRole={selecting ? 'checkbox' : 'button'}
      accessibilityState={selecting ? { checked: selected } : undefined}
      accessibilityLabel={`${file.name}, ${details}`}
      onPress={() => onPress(file)}
      onLongPress={() => onLongPress(file)}
      style={({ pressed }) => [styles.row, (pressed || selected) && { backgroundColor: theme.accentSoft }]}>
      <Icon name={selected ? 'check_circle' : iconFor(file.mimeType)} size={28} color={theme.accentText} />
      <View style={styles.text}>
        <ThemedText type="smallBold" numberOfLines={1}>
          {file.name}
        </ThemedText>
        <ThemedText type="caption" themeColor="textTertiary">
          {details}
        </ThemedText>
      </View>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Spacing.three,
    minHeight: 56,
    paddingVertical: Spacing.two,
    paddingHorizontal: Spacing.two,
    borderRadius: Radius.md,
  },
  text: {
    flex: 1,
    gap: Spacing.half,
  },
});
