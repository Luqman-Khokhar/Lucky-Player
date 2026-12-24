import * as MediaLibrary from 'expo-media-library';
import { useCallback } from 'react';

import { useMediaActions, useMediaCapabilities } from '@/features/media-actions/use-media-actions';
import Vault, { type Original } from '@modules/vault';
import { deleteMedia } from '@modules/vlc-player';

const PERMISSIONS = { images: 'photo', video: 'video', audio: 'audio' } as const;

/**
 * Removes originals the vault has copied, through the app's own delete path for MediaStore items. Android asks for
 * confirmation. What was really removed is checked afterwards by trying to open each original again.
 */
export function useRemoveOriginals() {
  const videos = useMediaActions('video');
  const tracks = useMediaActions('audio');
  const { canDelete } = useMediaCapabilities();

  const canRemove = useCallback((item: Original) => canDelete && item.kind !== null && item.mediaUri !== null, [canDelete]);

  /** Resolves the originals that are still on the phone. */
  const remove = useCallback(
    async (items: Original[]): Promise<Original[]> => {
      try {
        for (const kind of ['video', 'audio', 'images'] as const) {
          const group = items.filter((item) => item.kind === kind && canRemove(item));
          if (group.length === 0) continue;
          Vault.expectSystemDialog();
          // Without access to every file of the kind, the delete cannot be checked, so it is not tried.
          const permission = await MediaLibrary.requestPermissionsAsync(false, [PERMISSIONS[kind]]);
          if (!permission.granted || permission.accessPrivileges === 'limited') continue;
          Vault.expectSystemDialog();
          const targets = group.map((item) => ({ uri: item.mediaUri!, name: item.name, size: item.size, source: 'mediastore' }));
          if (kind === 'images') await deleteMedia(targets.map((item) => item.uri), 'images').catch(() => undefined);
          else await (kind === 'video' ? videos : tracks).deleteItems(targets);
        }
        const present = new Set(await Vault.stillPresent(items.map((item) => item.uri)));
        return items.filter((item) => present.has(item.uri));
      } finally {
        Vault.systemDialogClosed();
      }
    },
    [canRemove, videos, tracks]
  );

  return { canRemove, remove };
}
