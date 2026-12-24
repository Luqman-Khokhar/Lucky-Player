import { ActivityIndicator, StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { Button } from '@/components/ui/button';
import { Radius, Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';
import { formatBytes } from '@/utils/format';
import Vault, { type TransferProgress } from '@modules/vault';

import type { Notice } from './use-vault-transfers';

function describe({ kind, index, count, bytes, total }: TransferProgress) {
  const verb = { import: 'Adding', export: 'Exporting', remove: 'Removing' }[kind];
  // A full bar still has the read-back check to go.
  const amount = total > 0 ? `${Math.min(100, Math.floor((bytes / total) * 100))}%` : formatBytes(bytes);
  return `${verb} ${index + 1} of ${count} · ${amount}`;
}

type VaultStatusCardProps = {
  busy: boolean;
  progress: TransferProgress | null;
  notice: Notice | null;
  onDismiss: () => void;
};

/** Progress while files move, then what happened. */
export function VaultStatusCard({ busy, progress, notice, onDismiss }: VaultStatusCardProps) {
  const theme = useTheme();
  const card = [styles.card, { backgroundColor: theme.backgroundElement, borderColor: theme.border }];

  if (busy && progress) {
    return (
      <View style={card} accessibilityLiveRegion="polite">
        <View style={styles.row}>
          <ActivityIndicator color={theme.accent} />
          <ThemedText type="smallBold">{describe(progress)}</ThemedText>
        </View>
        <Button label="Cancel" variant="secondary" onPress={() => Vault.cancelTransfer()} />
      </View>
    );
  }
  if (!notice) return null;

  return (
    <View style={card} accessibilityLiveRegion="polite">
      <ThemedText type="smallBold">{notice.title}</ThemedText>
      {notice.lines.slice(0, MAX_LINES).map((line, position) => (
        <ThemedText key={position} type="small" themeColor="textSecondary">
          {line}
        </ThemedText>
      ))}
      {notice.lines.length > MAX_LINES ? (
        <ThemedText type="small" themeColor="textSecondary">
          and {notice.lines.length - MAX_LINES} more
        </ThemedText>
      ) : null}
      <Button label="OK" variant="ghost" onPress={onDismiss} />
    </View>
  );
}

const MAX_LINES = 6;

const styles = StyleSheet.create({
  card: {
    gap: Spacing.two,
    padding: Spacing.three,
    marginBottom: Spacing.two,
    borderRadius: Radius.md,
    borderWidth: StyleSheet.hairlineWidth,
  },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Spacing.two,
  },
});
