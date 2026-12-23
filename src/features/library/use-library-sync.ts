import { useEffect } from 'react';
import { AppState } from 'react-native';

import { useAppDispatch } from '@/store';
import { reconcilePendingOp } from '@/features/media-actions/reconcile';
import { isMediaOpInFlight } from '@/features/media-actions/use-media-actions';
import { libraryChanged, resolveLibraryPermission, scanLibrary } from '@/store/library-slice';

/**
 * Checks video access and rescans on launch and whenever the app returns to the foreground
 * (videos may have been downloaded or deleted meanwhile). The scan thunk throttles repeats and
 * still scans added folders when media access is denied.
 */
export function useLibrarySync() {
  const dispatch = useAppDispatch();

  useEffect(() => {
    const refresh = (force: boolean) => {
      dispatch(resolveLibraryPermission({ request: false }))
        .unwrap()
        .then(() => dispatch(scanLibrary({ force })))
        .catch((error: unknown) => console.warn('[library] permission check failed', error));
    };

    // A delete interrupted last time is settled before the first scan.
    reconcilePendingOp()
      .then((count) => {
        if (count > 0) dispatch(libraryChanged());
      })
      .catch((error: unknown) => console.warn('[library] pending media operation not settled', error))
      .finally(() => refresh(true));
    const subscription = AppState.addEventListener('change', (status) => {
      if (status === 'active' && !isMediaOpInFlight()) refresh(false);
    });
    return () => subscription.remove();
  }, [dispatch]);
}
