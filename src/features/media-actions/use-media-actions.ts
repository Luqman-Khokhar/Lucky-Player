import { useCallback, useEffect, useState } from 'react';

import { applyRename, clearPendingOp, savePendingOp, softDeleteMedia } from '@/db';
import { isHandedOff } from '@/features/player/use-background-audio';
import { store, useAppDispatch } from '@/store';
import { libraryChanged, refreshLibraryCounts, scanLibrary } from '@/store/library-slice';
import { formatCount } from '@/utils/format';
import VlcPlayer, {
  MediaOpError,
  audioQueueRemoveUris,
  deleteMedia,
  getMediaCapabilities,
  renameMedia,
  type MediaCapabilities,
  type MediaKind,
} from '@modules/vlc-player';

import { mediaErrorMessage } from './media-errors';
import { reconcilePendingOp } from './reconcile';
import { validateRename } from './rename-rules';

/** What the actions need to know about a library row. */
export type MediaTarget = { uri: string; name: string; size: number; source: string };

export type DeleteSummary = {
  status: 'done' | 'partial' | 'cancelled' | 'failed' | 'unsupported_source' | 'unsupported' | 'busy';
  deleted: number;
  failed: number;
  /** Text to show the user; null when nothing needs saying. */
  message: string | null;
};

export type RenameSummary =
  | { ok: true; name: string; renamedTo: string | null }
  | { ok: false; field: 'name' | 'extension' | null; message: string };

const NO_CAPABILITIES: MediaCapabilities = { apiLevel: 0, canDeleteMediaStore: false, canRenameMediaStore: false };
const SCAN_WAIT_MS = 15_000;
/** Coming back from Android's prompt resumes the app; that resume is not a reason to rescan. */
const RESUME_QUIET_MS = 3000;

let capabilities: Promise<MediaCapabilities> | null = null;
let inFlight = false;
let finishedAt = 0;

/** True while a delete or rename of this app is running, or has only just finished. */
export function isMediaOpInFlight(): boolean {
  return inFlight || Date.now() - finishedAt < RESUME_QUIET_MS;
}

function loadCapabilities(): Promise<MediaCapabilities> {
  capabilities ??= getMediaCapabilities();
  return capabilities;
}

/** What this phone allows. Both flags stay false until known, so the actions never flash in and out. */
export function useMediaCapabilities(): { canDelete: boolean; canRename: boolean } {
  const [value, setValue] = useState<MediaCapabilities>(NO_CAPABILITIES);
  useEffect(() => {
    let active = true;
    loadCapabilities().then((next) => {
      if (active) setValue(next);
    });
    return () => {
      active = false;
    };
  }, []);
  return { canDelete: value.canDeleteMediaStore, canRename: value.canRenameMediaStore };
}

async function waitForScanIdle(): Promise<void> {
  const start = Date.now();
  while (store.getState().library.scanStatus === 'scanning' && Date.now() - start < SCAN_WAIT_MS) {
    await new Promise<void>((resolve) => setTimeout(resolve, 200));
  }
}

/** Stops casting and background playback that use a file about to disappear. */
async function stopUsers(kind: MediaKind, gone: ReadonlySet<string>): Promise<void> {
  const castUri = store.getState().cast.playback?.uri;
  if (castUri && gone.has(castUri)) await VlcPlayer.castControl('stop', 0).catch(() => undefined);
  if (kind === 'audio') await audioQueueRemoveUris([...gone]).catch(() => undefined);
  // A video whose sound the music service holds: it is not in a queue we manage, so stop it outright.
  for (const uri of gone) {
    if (isHandedOff(uri)) {
      await VlcPlayer.audioStop().catch(() => undefined);
      break;
    }
  }
}

function summarize(kind: MediaKind, total: number, deleted: number, failed: number, cancelled: boolean): DeleteSummary {
  const noun = kind === 'video' ? 'video' : 'track';
  if (cancelled && deleted === 0) return { status: 'cancelled', deleted, failed, message: null };
  if (failed === 0 && !cancelled) {
    return { status: 'done', deleted, failed, message: `Deleted ${formatCount(deleted, noun)}` };
  }
  const parts = [`Deleted ${deleted} of ${total}`];
  if (failed > 0) parts.push(`${formatCount(failed, noun)} could not be deleted`);
  if (cancelled) parts.push('the rest was cancelled');
  return { status: 'partial', deleted, failed, message: `${parts.join('. ')}.` };
}

/** Delete and rename for MediaStore files. Everything here returns a result; nothing throws. */
export function useMediaActions(kind: MediaKind) {
  const dispatch = useAppDispatch();

  const deleteItems = useCallback(
    async (items: readonly MediaTarget[]): Promise<DeleteSummary> => {
      if (items.length === 0) return { status: 'done', deleted: 0, failed: 0, message: null };
      if (items.some((item) => item.source !== 'mediastore')) {
        return { status: 'unsupported_source', deleted: 0, failed: items.length, message: 'Folder was added read-only' };
      }
      const caps = await loadCapabilities();
      if (!caps.canDeleteMediaStore) {
        return { status: 'unsupported', deleted: 0, failed: items.length, message: 'Deleting needs Android 11 or newer' };
      }
      if (inFlight) return { status: 'busy', deleted: 0, failed: 0, message: 'Another change is still running.' };
      inFlight = true;
      try {
        const uris = [...new Set(items.map((item) => item.uri))];
        // Written first: if the app dies while the system prompt is up, the next launch settles what was deleted.
        await savePendingOp({ op: 'delete', kind, uris, startedAt: Date.now() });
        let result;
        try {
          result = await deleteMedia(uris, kind);
        } catch (error) {
          // The files may or may not be gone; ask MediaStore instead of guessing.
          await reconcilePendingOp().catch(() => undefined);
          dispatch(libraryChanged());
          const message = mediaErrorMessage(error, 'Could not delete the files.');
          return { status: 'failed', deleted: 0, failed: uris.length, message };
        }
        const gone = new Set(result.deleted);
        await softDeleteMedia(kind, result.deleted);
        await stopUsers(kind, gone);
        await clearPendingOp();
        dispatch(libraryChanged());
        dispatch(refreshLibraryCounts());
        // A scan that was already reading may write the deleted files back: rescan after it, without waiting here.
        if (store.getState().library.scanStatus === 'scanning') {
          waitForScanIdle().then(() => dispatch(scanLibrary({ force: true })));
        }
        return summarize(kind, uris.length, result.deleted.length, result.failed.length, result.cancelled);
      } catch (error) {
        console.warn('[media] delete failed', error);
        return { status: 'failed', deleted: 0, failed: items.length, message: 'Could not delete the files.' };
      } finally {
        inFlight = false;
        finishedAt = Date.now();
      }
    },
    [dispatch, kind]
  );

  const renameItem = useCallback(
    async (item: MediaTarget, baseName: string, extension: string): Promise<RenameSummary> => {
      if (item.source !== 'mediastore') return { ok: false, field: null, message: 'Folder was added read-only' };
      const check = validateRename(kind, baseName, extension);
      if (!check.ok) return { ok: false, field: check.field, message: check.message };
      const caps = await loadCapabilities();
      if (!caps.canRenameMediaStore) return { ok: false, field: null, message: 'Renaming needs Android 11 or newer' };
      if (inFlight) return { ok: false, field: null, message: 'Another change is still running.' };
      inFlight = true;
      try {
        const result = await renameMedia(item.uri, check.base, check.extension, kind);
        await applyRename(kind, item.uri, result);
        dispatch(libraryChanged());
        return { ok: true, name: result.name, renamedTo: result.renamedTo };
      } catch (error) {
        const field =
          error instanceof MediaOpError
            ? error.code === 'ERR_EXT_NOT_ALLOWED'
              ? 'extension'
              : error.code === 'ERR_NAME_EXISTS' || error.code === 'ERR_NAME_INVALID'
                ? 'name'
                : null
            : null;
        if (!(error instanceof MediaOpError)) console.warn('[media] rename failed', error);
        return { ok: false, field, message: mediaErrorMessage(error, 'Could not rename the file.') };
      } finally {
        inFlight = false;
        finishedAt = Date.now();
      }
    },
    [dispatch, kind]
  );

  return { deleteItems, renameItem };
}
