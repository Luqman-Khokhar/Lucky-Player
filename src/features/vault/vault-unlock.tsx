import { useEffect, useState } from 'react';

import { ThemedText } from '@/components/themed-text';
import { Button } from '@/components/ui/button';
import { TextField } from '@/components/ui/text-input';
import Vault, { type VaultAttempt, type VaultStatus } from '@modules/vault';

import { NewSecretForm } from './new-secret-form';
import { ResetSheet } from './reset-sheet';
import { SecretField } from './secret-fields';
import { isCancelled, vaultErrorMessage } from './use-vault';
import { VaultFrame } from './vault-frame';

/** Seconds left of a lockout that lasts `ms` from when it was reported. */
function useCountdown(ms: number) {
  const [left, setLeft] = useState(() => Math.ceil(ms / 1000));
  useEffect(() => {
    const end = Date.now() + ms;
    const update = () => setLeft(Math.max(0, Math.ceil((end - Date.now()) / 1000)));
    update();
    if (ms <= 0) return;
    const timer = setInterval(update, 1000);
    return () => clearInterval(timer);
  }, [ms]);
  return left;
}

function formatWait(seconds: number) {
  const minutes = Math.floor(seconds / 60);
  return minutes > 0 ? `${minutes} min ${seconds % 60} s` : `${seconds} s`;
}

type VaultUnlockProps = { status: VaultStatus; onDone: () => void; onRefresh: () => void };

export function VaultUnlock({ status, onDone, onRefresh }: VaultUnlockProps) {
  const kind = status.secretKind ?? 'pin';
  const [secret, setSecret] = useState('');
  const [code, setCode] = useState('');
  const [recovering, setRecovering] = useState(false);
  const [resetting, setResetting] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [lockoutMs, setLockoutMs] = useState(status.lockoutMs);
  const wait = useCountdown(lockoutMs);

  const attempt = async (action: () => Promise<VaultAttempt>, wrong: string) => {
    setBusy(true);
    setError(null);
    try {
      const result = await action();
      if (result.ok) {
        // Stays on this screen if the app was left mid-way, so it must not stay busy.
        onDone();
      } else {
        setLockoutMs(result.lockoutMs);
        setSecret('');
        setError(wrong);
      }
    } catch (reason) {
      setError(vaultErrorMessage(reason));
    }
    setBusy(false);
  };

  const unlock = () => {
    if (!secret || busy || wait > 0) return;
    void attempt(() => Vault.unlock(secret), kind === 'pin' ? 'Wrong PIN' : 'Wrong password');
  };

  const useFingerprint = async () => {
    setBusy(true);
    setError(null);
    try {
      await Vault.unlockBiometric();
      onDone();
      setBusy(false);
    } catch (reason) {
      if (!isCancelled(reason)) setError(vaultErrorMessage(reason));
      setBusy(false);
      // The fingerprint slot may just have been turned off.
      onRefresh();
    }
  };

  return (
    <VaultFrame
      title={recovering ? 'Recover vault' : 'Vault locked'}
      overlay={<ResetSheet open={resetting} onClose={() => setResetting(false)} onDone={onDone} />}>
      {recovering ? (
        <>
          <TextField label="Recovery code" value={code} onChangeText={setCode} autoCapitalize="characters" maxLength={40} error={error} />
          <NewSecretForm
            submitLabel="Recover and set new lock"
            busy={busy}
            onSubmit={(next) => void attempt(() => Vault.recover(code, next), 'That recovery code is not right')}
          />
          <Button
            label="Back to unlock"
            variant="ghost"
            onPress={() => {
              setRecovering(false);
              setError(null);
            }}
          />
        </>
      ) : (
        <>
          {status.biometric.invalidated ? (
            <ThemedText type="small" themeColor="warning" accessibilityLiveRegion="polite">
              The fingerprints on this phone changed, so fingerprint unlock is off. Use your vault{' '}
              {kind === 'pin' ? 'PIN' : 'password'}, then turn it on again in vault settings.
            </ThemedText>
          ) : null}
          <SecretField
            label={kind === 'pin' ? 'PIN' : 'Password'}
            kind={kind}
            value={secret}
            onChange={setSecret}
            error={error}
            onSubmit={unlock}
          />
          {wait > 0 ? (
            <ThemedText type="small" themeColor="warning" accessibilityLiveRegion="polite">
              Too many wrong attempts. Try again in {formatWait(wait)}.
            </ThemedText>
          ) : null}
          <Button label={busy ? 'Unlocking...' : 'Unlock'} icon="lock_open" disabled={busy || wait > 0 || !secret} onPress={unlock} />
          {status.biometric.enabled && status.biometric.availability === 'available' ? (
            <Button label="Use fingerprint" variant="secondary" icon="fingerprint" disabled={busy} onPress={useFingerprint} />
          ) : null}
          {status.hasRecovery ? (
            <Button
              label="Use recovery code"
              variant="ghost"
              onPress={() => {
                setRecovering(true);
                setError(null);
              }}
            />
          ) : null}
          <Button label="Erase vault" variant="ghost" onPress={() => setResetting(true)} />
        </>
      )}
    </VaultFrame>
  );
}
