import { useCallback, useEffect, useState } from 'react';

import Vault, { type VaultFile } from '@modules/vault';

import { vaultErrorMessage } from './use-vault';

/** The vault's list, newest first. Null while it is being read. */
export function useVaultFiles() {
  const [files, setFiles] = useState<VaultFile[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  const reload = useCallback(async () => {
    try {
      const next = await Vault.listFiles();
      setFiles(next.sort((a, b) => b.addedAt - a.addedAt));
      setError(null);
    } catch (reason) {
      setError(vaultErrorMessage(reason));
    }
  }, []);

  useEffect(() => {
    void reload();
  }, [reload]);

  return { files, error, reload };
}
