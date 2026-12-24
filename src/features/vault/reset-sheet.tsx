import { useState } from 'react';
import { StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { BottomSheet } from '@/components/ui/bottom-sheet';
import { Button } from '@/components/ui/button';
import { Spacing } from '@/constants/theme';
import Vault from '@modules/vault';

import { vaultErrorMessage } from './use-vault';

type ResetSheetProps = { open: boolean; onClose: () => void; onDone: () => void };

export function ResetSheet({ open, onClose, onDone }: ResetSheetProps) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const erase = async () => {
    setBusy(true);
    try {
      await Vault.reset();
      setError(null);
      onClose();
      onDone();
    } catch (reason) {
      setError(vaultErrorMessage(reason));
    } finally {
      setBusy(false);
    }
  };

  return (
    <BottomSheet open={open} title="Erase vault?" onClose={onClose}>
      <View style={styles.body}>
        <ThemedText type="small">
          Everything in the vault is destroyed for good. It cannot be recovered, not even with the recovery code.
        </ThemedText>
        {error ? (
          <ThemedText type="small" themeColor="danger" accessibilityLiveRegion="polite">
            Error: {error}
          </ThemedText>
        ) : null}
        <Button label={busy ? 'Erasing...' : 'Erase everything'} variant="danger" icon="delete_forever" disabled={busy} onPress={erase} />
        <Button label="Keep the vault" variant="secondary" onPress={onClose} />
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
