import { useState } from 'react';
import { StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { BottomSheet } from '@/components/ui/bottom-sheet';
import { Button } from '@/components/ui/button';
import { Radius, Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';
import Vault from '@modules/vault';

import { NewSecretForm } from './new-secret-form';
import { BIOMETRIC_NOTE, isCancelled, vaultErrorMessage } from './use-vault';
import { VaultFrame } from './vault-frame';

function formatRecoveryCode(code: string) {
  return (code.match(/.{1,5}(?=.{6})|.+/g) ?? [code]).join('-');
}

/**
 * Choose the lock, save the recovery code, then optionally turn on fingerprint unlock. Nothing is created until the
 * recovery question is answered.
 */
export function VaultSetup({ onDone }: { onDone: () => void }) {
  const theme = useTheme();
  const [pending, setPending] = useState<{ secret: string; code: string } | null>(null);
  const [skipping, setSkipping] = useState(false);
  const [offerFingerprint, setOfferFingerprint] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const chooseSecret = async (secret: string) => {
    try {
      setPending({ secret, code: await Vault.generateRecoveryCode() });
      setError(null);
    } catch (reason) {
      setError(vaultErrorMessage(reason));
    }
  };

  const create = async (code: string | null) => {
    if (!pending) return;
    setSkipping(false);
    setBusy(true);
    try {
      await Vault.create(pending.secret, code);
      const status = await Vault.getStatus();
      if (!status.unlocked || status.biometric.availability !== 'available') return onDone();
      setOfferFingerprint(true);
    } catch (reason) {
      setError(vaultErrorMessage(reason));
    }
    setBusy(false);
  };

  const enableFingerprint = async () => {
    if (!pending) return;
    setBusy(true);
    setError(null);
    try {
      await Vault.enableBiometric(pending.secret);
      onDone();
    } catch (reason) {
      if (!isCancelled(reason)) setError(vaultErrorMessage(reason));
      setBusy(false);
    }
  };

  const failure = error ? (
    <ThemedText type="small" themeColor="danger" accessibilityLiveRegion="polite">
      Error: {error}
    </ThemedText>
  ) : null;

  if (offerFingerprint) {
    return (
      <VaultFrame title="Fingerprint unlock">
        <ThemedText type="small" themeColor="textSecondary">
          Open the vault with a fingerprint instead of typing. This is optional.
        </ThemedText>
        <ThemedText type="small">{BIOMETRIC_NOTE}</ThemedText>
        <Button label="Turn on fingerprint unlock" icon="fingerprint" disabled={busy} onPress={enableFingerprint} />
        <Button label="Not now" variant="ghost" disabled={busy} onPress={onDone} />
        {failure}
      </VaultFrame>
    );
  }

  return (
    <VaultFrame
      title={pending ? 'Recovery code' : 'Set up vault'}
      overlay={
        <BottomSheet open={skipping} title="Skip recovery?" onClose={() => setSkipping(false)}>
          <View style={styles.sheet}>
            <ThemedText type="small">
              Without a recovery code, a forgotten PIN or password means every file in the vault is lost.
            </ThemedText>
            <Button label="Continue without a code" variant="danger" onPress={() => create(null)} />
            <Button label="Go back" variant="secondary" onPress={() => setSkipping(false)} />
          </View>
        </BottomSheet>
      }>
      {pending ? (
        <>
          <ThemedText type="small" themeColor="textSecondary">
            Write this down and keep it away from this phone. It opens the vault if you forget your lock, and it is shown
            only now.
          </ThemedText>
          <ThemedText
            type="subtitle"
            selectable
            style={[styles.code, { backgroundColor: theme.backgroundElement, borderColor: theme.borderStrong }]}>
            {formatRecoveryCode(pending.code)}
          </ThemedText>
          <Button label={busy ? 'Securing...' : 'I have saved it'} disabled={busy} onPress={() => create(pending.code)} />
          <Button label="Skip" variant="ghost" disabled={busy} onPress={() => setSkipping(true)} />
        </>
      ) : (
        <NewSecretForm submitLabel="Continue" onSubmit={chooseSecret} />
      )}
      {failure}
    </VaultFrame>
  );
}

const styles = StyleSheet.create({
  code: {
    textAlign: 'center',
    padding: Spacing.three,
    borderRadius: Radius.md,
    borderWidth: StyleSheet.hairlineWidth,
  },
  sheet: {
    gap: Spacing.three,
    padding: Spacing.four,
  },
});
