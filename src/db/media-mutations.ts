import type { MediaKind, RenameMediaResult } from '@modules/vlc-player';

import { getDatabase, withWriteTransaction } from './connection';
import { getSetting, setSetting } from './queries';

/** Rows per statement; keeps the bound-parameter count well under SQLite's limit. */
const CHUNK = 500;

export const PENDING_OP_KEY = 'media.pendingOp';

export type PendingMediaOp = {
  op: 'delete';
  kind: MediaKind;
  uris: string[];
  startedAt: number;
};

function placeholders(count: number): string {
  return new Array(count).fill('?').join(', ');
}

/**
 * Soft-deletes media after the files were removed from the device, and drops everything that points at them:
 * saved playback positions and playlist entries. Deleted MediaStore videos also take their folder-picker copies
 * (same name and size) along, since those are the same file.
 * Returns how many library rows were soft-deleted.
 */
export async function softDeleteMedia(kind: MediaKind, uris: readonly string[]): Promise<number> {
  const unique = [...new Set(uris)];
  if (unique.length === 0) return 0;
  const table = kind === 'video' ? 'videos' : 'audio';
  const db = await getDatabase();
  const now = Date.now();
  let changed = 0;
  await withWriteTransaction(db, async (txn) => {
    for (let start = 0; start < unique.length; start += CHUNK) {
      const chunk = unique.slice(start, start + CHUNK);
      const marks = placeholders(chunk.length);
      if (kind === 'video') {
        // Before the rows are marked: the copies are found through the still-live MediaStore rows.
        await txn.runAsync(
          `UPDATE videos SET deleted_at = ? WHERE source = 'saf' AND deleted_at IS NULL AND EXISTS (
             SELECT 1 FROM videos m
             WHERE m.uri IN (${marks}) AND m.source = 'mediastore' AND m.name = videos.name AND m.size = videos.size)`,
          [now, ...chunk]
        );
      }
      const result = await txn.runAsync(
        `UPDATE ${table} SET deleted_at = ? WHERE uri IN (${marks}) AND deleted_at IS NULL`,
        [now, ...chunk]
      );
      changed += result.changes;
      await txn.runAsync(`DELETE FROM playback_state WHERE uri IN (${marks})`, chunk);
      await txn.runAsync(`DELETE FROM playlist_items WHERE uri IN (${marks})`, chunk);
    }
  });
  return changed;
}

/** Stores a successful rename: file name, MIME type, modified time and size. The list title of music is left alone. */
export async function applyRename(kind: MediaKind, uri: string, result: RenameMediaResult): Promise<void> {
  const table = kind === 'video' ? 'videos' : 'audio';
  const db = await getDatabase();
  await db.runAsync(`UPDATE ${table} SET name = ?, mime_type = ?, mtime = ?, size = ? WHERE uri = ?`, [
    result.name,
    result.mimeType,
    result.modifiedAt,
    result.size,
    uri,
  ]);
}

/** Written before the system delete prompt so a kill mid-delete can be reconciled on the next launch. */
export async function savePendingOp(op: PendingMediaOp): Promise<void> {
  await setSetting(PENDING_OP_KEY, JSON.stringify(op));
}

export async function getPendingOp(): Promise<PendingMediaOp | null> {
  const raw = await getSetting(PENDING_OP_KEY);
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as Partial<PendingMediaOp>;
    if (
      parsed.op === 'delete' &&
      (parsed.kind === 'video' || parsed.kind === 'audio') &&
      Array.isArray(parsed.uris) &&
      parsed.uris.every((uri) => typeof uri === 'string')
    ) {
      return { op: 'delete', kind: parsed.kind, uris: parsed.uris, startedAt: Number(parsed.startedAt) || 0 };
    }
  } catch {
    // Unreadable: treated as no pending operation and cleared by the caller.
  }
  return null;
}

export async function clearPendingOp(): Promise<void> {
  const db = await getDatabase();
  await db.runAsync('DELETE FROM settings WHERE key = ?', [PENDING_OP_KEY]);
}
