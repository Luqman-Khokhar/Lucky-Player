import { clearPendingOp, getPendingOp, softDeleteMedia } from '@/db';
import { checkMediaExists } from '@modules/vlc-player';

/**
 * Finishes a delete that was cut short (app killed or crashed while the system prompt was up): files that are gone
 * from MediaStore are soft-deleted. Resolves how many uris were gone. Keeps the record when MediaStore cannot be asked.
 */
export async function reconcilePendingOp(): Promise<number> {
  const op = await getPendingOp();
  if (!op) return 0;
  const present = new Set(await checkMediaExists(op.uris));
  const missing = op.uris.filter((uri) => !present.has(uri));
  await softDeleteMedia(op.kind, missing);
  await clearPendingOp();
  return missing.length;
}
