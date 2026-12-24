import { useState } from 'react';

import { ThemedText } from '@/components/themed-text';
import { Button } from '@/components/ui/button';
import { SettingsSection } from '@/features/settings/settings-section';
import Vault, { type VaultStatus } from '@modules/vault';

import { SecretField } from './secret-fields';
import { BIOMETRIC_NOTE, isCancelled, vaultErrorMessage } from './use-vault';

const UNAVAILABLE = {
  none_enrolled: 'No fingerprint is enrolled. Add one in the phone settings first.',
  no_hardware: 'This phone has no fingerprint sensor the vault can use.',
  unavailable: 'Fingerprint unlock is not available on this phone right now.',
};

export function FingerprintSection({ status, onChange }: { status: VaultStatus; onChange: () => void }) {
  const kind = status.secretKind ?? 'pin';
  const { availability, enabled, invalidated } = status.biometric;
  const [secret, setSecret] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const enable = async () => {
    if (!secret || busy) return;
    setBusy(true);
    setError(null);
    try {
      const result = await Vault.enableBiometric(secret);
      if (result.ok) setSecret('');
      else setError(kind === 'pin' ? 'Wrong PIN' : 'Wrong password');
    } catch (reason) {
      if (!isCancelled(reason)) setError(vaultErrorMessage(reason));
    }
    setBusy(false);
    onChange();
  };

  const disable = async () => {
    try {
      await Vault.disableBiometric();
      setError(null);
    } catch (reason) {
      setError(vaultErrorMessage(reason));
    }
    onChange();
  };

  return (
    <SettingsSection title="Fingerprint unlock">
      <ThemedText type="small" themeColor="textSecondary">
        {BIOMETRIC_NOTE}
      </ThemedText>
      {invalidated ? (
        <ThemedText type="small" themeColor="warning">
          It was turned off because the fingerprints on this phone changed.
        </ThemedText>
      ) : null}
      {enabled ? (
        <Button label="Turn off" variant="secondary" onPress={disable} />
      ) : availability === 'available' ? (
        <>
          <SecretField
            label={kind === 'pin' ? 'Vault PIN' : 'Vault password'}
            kind={kind}
            value={secret}
            onChange={(value) => {
              Vault.touch();
              setSecret(value);
            }}
            error={error}
            onSubmit={enable}
          />
          <Button label="Turn on" icon="fingerprint" disabled={busy || !secret} onPress={enable} />
        </>
      ) : (
        <ThemedText type="small">{UNAVAILABLE[availability]}</ThemedText>
      )}
      {error && (enabled || availability !== 'available') ? (
        <ThemedText type="small" themeColor="danger" accessibilityLiveRegion="polite">
          Error: {error}
        </ThemedText>
      ) : null}
    </SettingsSection>
  );
}
