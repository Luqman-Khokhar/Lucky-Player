import { useCallback, useEffect, useState } from 'react';

import { formatCount } from '@/utils/format';
import Vault, { type Original, type RemoveResult, type TransferProgress, type VaultFile } from '@modules/vault';

import { requestRemoveAccess } from './remove-access';
import { useRemoveOriginals } from './remove-originals';
import { vaultErrorMessage } from './use-vault';

export type Notice = { title: string; lines: string[] };

export type Removal = RemoveResult & { canCheck: boolean };

/** Adding to, exporting from and removing from the vault: progress, what to tell the user, and the offer to remove originals. */
export function useVaultTransfers(onChange: () => void) {
  const [busy, setBusy] = useState(false);
  const [progress, setProgress] = useState<TransferProgress | null>(null);
  const [notice, setNotice] = useState<Notice | null>(null);
  const [originals, setOriginals] = useState<Original[]>([]);
  const { canRemove, remove } = useRemoveOriginals();
  const [removal, setRemoval] = useState<Removal | null>(null);

  useEffect(() => {
    const subscription = Vault.addListener('onProgress', setProgress);
    return () => {
      subscription.remove();
      // Leaving the screen takes its Cancel button with it, so the transfer stops too.
      Vault.cancelTransfer();
    };
  }, []);

  const run = useCallback(
    async (work: () => Promise<void>) => {
      setBusy(true);
      setNotice(null);
      try {
        await work();
      } catch (reason) {
        setNotice({ title: 'That did not work', lines: [vaultErrorMessage(reason)] });
      }
      setProgress(null);
      setBusy(false);
      onChange();
    },
    [onChange]
  );

  const add = useCallback(
    () =>
      run(async () => {
        const uris = await Vault.pickFiles();
        if (uris.length === 0) return;
        const result = await Vault.importFiles(uris);
        const lines = result.failed.map((item) => `Not added: ${item.name}. ${item.message}.`);
        if (result.cancelled) lines.push('Stopped before the rest was added.');
        setNotice({ title: `Added ${formatCount(result.imported.length, 'file')}`, lines });
        if (result.imported.length > 0) setOriginals(await Vault.findOriginals(result.imported));
      }),
    [run]
  );

  const exportFiles = useCallback(
    (files: VaultFile[]) =>
      run(async () => {
        Vault.expectSystemDialog();
        const folder = await Vault.pickExportFolder();
        if (!folder) return;
        const result = await Vault.exportFiles(files.map((file) => file.id), folder);
        const lines = result.failed.map((name) => `Not exported: ${name}`);
        if (result.cancelled) lines.push('Stopped before the rest was exported.');
        lines.push('The copies in the folder you chose are not encrypted. The vault still holds its own.');
        setNotice({ title: `Exported ${formatCount(result.exported, 'file')}`, lines });
      }),
    [run]
  );

  const removeFiles = useCallback(
    (files: VaultFile[]) =>
      run(async () => {
        const { canWrite, canCheck } = await requestRemoveAccess(files);
        if (!canWrite) {
          setNotice({ title: 'Nothing was removed', lines: ['Allow storage access to remove files from the vault.'] });
          return;
        }
        setRemoval({ ...(await Vault.removeFiles(files.map((file) => file.id))), canCheck });
      }),
    [run]
  );

  const removeOriginals = useCallback(() => {
    const picked = originals;
    setOriginals([]);
    return run(async () => {
      const left = await remove(picked);
      setNotice({
        title: `Removed ${formatCount(picked.length - left.length, 'original')}`,
        lines: left.map((item) => `Still on your phone, delete it yourself: ${item.name}`),
      });
    });
  }, [originals, remove, run]);

  const keepOriginals = useCallback(() => {
    const picked = originals;
    setOriginals([]);
    setNotice((current) => ({
      title: current?.title ?? 'Added to the vault',
      lines: [...(current?.lines ?? []), `${formatCount(picked.length, 'original')} kept, still visible outside the vault.`],
    }));
  }, [originals]);

  return {
    busy,
    progress,
    notice,
    dismissNotice: useCallback(() => setNotice(null), []),
    originals,
    removable: originals.filter(canRemove),
    fixed: originals.filter((item) => !canRemove(item)),
    add,
    exportFiles,
    removeFiles,
    removal,
    dismissRemoval: useCallback(() => setRemoval(null), []),
    removeOriginals,
    keepOriginals,
  };
}
