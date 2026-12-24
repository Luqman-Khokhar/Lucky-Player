import { useFocusEffect } from 'expo-router';
import { useCallback, useEffect, useState } from 'react';

import Vault, { type VaultStatus } from '@modules/vault';

export function vaultErrorMessage(error: unknown): string {
  return error instanceof Error && error.message ? error.message.replace(/^.*?Caused by: /s, '') : 'Something went wrong.';
}

/** A dismissed fingerprint prompt is a choice, not an error. */
export function isCancelled(error: unknown): boolean {
  return (error as { code?: unknown } | null)?.code === 'ERR_CANCELLED';
}

/** Said wherever fingerprint unlock is offered. */
export const BIOMETRIC_NOTE =
  'Any fingerprint enrolled on this phone can open the vault, not only yours. Adding a new fingerprint turns this off, and your vault PIN always works.';

/**
 * The vault's state, re-read on focus and whenever it locks. While a screen using it exists, even underneath
 * another one, the app is hidden from screenshots and black in recent apps.
 */
export function useVault() {
  const [status, setStatus] = useState<VaultStatus | null>(null);
  const [error, setError] = useState<string | null>(null);

  const refresh = useCallback(async () => {
    try {
      setStatus(await Vault.getStatus());
      setError(null);
    } catch (reason) {
      setError(vaultErrorMessage(reason));
    }
  }, []);

  useEffect(() => {
    const subscription = Vault.addListener('onLock', () => void refresh());
    return () => subscription.remove();
  }, [refresh]);

  // Tied to being mounted, not focused, so moving between vault screens never drops the protection.
  useEffect(() => {
    Vault.setSecure(true).catch(() => undefined);
    return () => {
      Vault.setSecure(false).catch(() => undefined);
    };
  }, []);

  useFocusEffect(
    useCallback(() => {
      void refresh();
    }, [refresh])
  );

  return { status, error, refresh };
}
