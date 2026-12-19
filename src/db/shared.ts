/** A saved position under this is not worth resuming (and does not count as "started"). */
export const RESUME_MIN_MS = 5000;
/** A saved position this close to the end counts as finished. */
export const RESUME_END_GUARD_MS = 10000;

/** Soft-delete pruning is skipped when a scan looks truncated: needs more than this many existing rows to apply the coverage check. */
export const PRUNE_GUARD_MIN_EXISTING = 20;
/** ...and the scan has to cover at least this share of them. */
export const PRUNE_GUARD_MIN_COVERAGE = 0.5;

export type SyncOptions = {
  /** false: upsert only, never soft-delete rows missing from the scan. Default true. */
  prune?: boolean;
  /** true: prune even when the scan looks truncated (manual rescan). */
  force?: boolean;
};

/**
 * Whether rows missing from a scan may be soft-deleted. An empty or much smaller scan usually means the source
 * (MediaStore, a revoked folder, a missing SD card) failed to answer, not that the user deleted everything.
 */
export function shouldPrune(label: string, scanned: number, existing: number, options?: SyncOptions): boolean {
  if (options?.prune === false) return false;
  if (options?.force) return true;
  if (scanned === 0 && existing > 0) {
    console.warn(`[library] ${label}: scan returned nothing but ${existing} rows exist; keeping them`);
    return false;
  }
  if (existing > PRUNE_GUARD_MIN_EXISTING && scanned < existing * PRUNE_GUARD_MIN_COVERAGE) {
    console.warn(`[library] ${label}: scan found ${scanned} of ${existing} rows; not pruning`);
    return false;
  }
  return true;
}
