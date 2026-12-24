import { useEffect, useState } from 'react';
import { StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { Button } from '@/components/ui/button';
import { Chip } from '@/components/ui/chip';
import { Spacing } from '@/constants/theme';
import { SettingsRow, SettingsSection } from '@/features/settings/settings-section';
import { useGoBack } from '@/hooks/use-go-back';
import Vault, { type VaultStatus } from '@modules/vault';

import { FingerprintSection } from './fingerprint-section';
import { NewSecretForm } from './new-secret-form';
import { ResetSheet } from './reset-sheet';
import { SecretField } from './secret-fields';
import { useVault, vaultErrorMessage } from './use-vault';
import { VaultFrame } from './vault-frame';

const TIMEOUTS = [
  { seconds: 15, label: '15 s' },
  { seconds: 30, label: '30 s' },
  { seconds: 60, label: '1 min' },
  { seconds: 300, label: '5 min' },
];

function ChangeSecret({ status }: { status: VaultStatus }) {
  const kind = status.secretKind ?? 'pin';
  const [current, setCurrent] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ ok: boolean; text: string } | null>(null);
  // Remounts the form to clear it after a change.
  const [round, setRound] = useState(0);

  const change = async (next: string) => {
    setBusy(true);
    setMessage(null);
    try {
      const result = await Vault.changeSecret(current, next);
      if (result.ok) {
        setMessage({ ok: true, text: 'Lock changed' });
        setCurrent('');
        setRound((value) => value + 1);
      } else {
        setMessage({ ok: false, text: 'The current one is wrong' });
      }
    } catch (reason) {
      setMessage({ ok: false, text: vaultErrorMessage(reason) });
    }
    setBusy(false);
  };

  return (
    <SettingsSection title="Change PIN or password">
      <SecretField
        label={kind === 'pin' ? 'Current PIN' : 'Current password'}
        kind={kind}
        value={current}
        onChange={(value) => {
          Vault.touch();
          setCurrent(value);
        }}
      />
      <NewSecretForm key={round} submitLabel="Change" busy={busy} onSubmit={change} />
      {message ? (
        <ThemedText type="small" themeColor={message.ok ? 'success' : 'danger'} accessibilityLiveRegion="polite">
          {message.text}
        </ThemedText>
      ) : null}
    </SettingsSection>
  );
}

export function VaultSettingsScreen() {
  const { status, refresh } = useVault();
  const goBack = useGoBack();
  const [resetting, setResetting] = useState(false);
  const locked = status !== null && !status.unlocked;

  // Locked, or just erased: the vault screen underneath shows the right thing.
  useEffect(() => {
    if (locked) goBack();
  }, [locked, goBack]);

  const changeTimeout = (seconds: number) => {
    Vault.setAutoLock(seconds).then(refresh, () => undefined);
  };

  return (
    <VaultFrame title="Vault settings" overlay={<ResetSheet open={resetting} onClose={() => setResetting(false)} onDone={refresh} />}>
      {status?.unlocked ? (
        <>
          <SettingsSection title="Auto-lock">
            <ThemedText type="small" themeColor="textSecondary">
              Locks after this long without a touch, and always when you leave the app.
            </ThemedText>
            <View style={styles.chips} accessibilityRole="radiogroup">
              {TIMEOUTS.map((option) => (
                <Chip
                  key={option.seconds}
                  radio
                  label={option.label}
                  selected={status.timeoutSec === option.seconds}
                  onPress={() => changeTimeout(option.seconds)}
                />
              ))}
            </View>
          </SettingsSection>
          <FingerprintSection status={status} onChange={refresh} />
          <ChangeSecret status={status} />
          <SettingsSection title="Recovery">
            <SettingsRow label="Code" value={status.hasRecovery ? 'Set up' : 'Skipped at setup'} />
          </SettingsSection>
          <Button label="Erase vault" variant="danger" icon="delete_forever" onPress={() => setResetting(true)} />
        </>
      ) : null}
    </VaultFrame>
  );
}

const styles = StyleSheet.create({
  chips: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: Spacing.two,
  },
});
