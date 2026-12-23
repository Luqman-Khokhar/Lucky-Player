import { createAsyncThunk, createSlice } from '@reduxjs/toolkit';
import * as MediaLibrary from 'expo-media-library';

import {
  addFolderSource,
  countTracks,
  countVideos,
  listFolderSources,
  markFolderScanFailed,
  removeFolderSource,
  syncFolderVideos,
  syncScannedAudio,
  syncScannedVideos,
  type FolderSource,
} from '@/db';
import VlcPlayer from '@modules/vlc-player';

export type LibraryPermission = 'unknown' | 'granted' | 'limited' | 'denied';

export type LibraryState = {
  permission: LibraryPermission;
  canAskAgain: boolean;
  scanStatus: 'idle' | 'scanning' | 'error';
  scanError: string | null;
  /** The last scan finished but part of it failed (audio, videos or some folders). */
  scanWarning: string | null;
  lastScanAt: number | null;
  videoCount: number;
  trackCount: number;
  /** Bumped whenever library rows change; queries refetch on change. */
  version: number;
};

const RESCAN_MIN_INTERVAL_MS = 30_000;
export const THUMBNAIL_CACHE_MAX_BYTES = 150 * 1024 * 1024;

const initialState: LibraryState = {
  permission: 'unknown',
  canAskAgain: true,
  scanStatus: 'idle',
  scanError: null,
  scanWarning: null,
  lastScanAt: null,
  videoCount: 0,
  trackCount: 0,
  version: 0,
};

function messageOf(error: unknown, fallback: string): string {
  return error instanceof Error ? error.message : fallback;
}

export const resolveLibraryPermission = createAsyncThunk(
  'library/permission',
  async ({ request }: { request: boolean }) => {
    // Android asks for video and audio access separately; the library needs both.
    const response = request
      ? await MediaLibrary.requestPermissionsAsync(false, ['video', 'audio'])
      : await MediaLibrary.getPermissionsAsync(false, ['video', 'audio']);
    const permission: LibraryPermission = !response.granted
      ? 'denied'
      : response.accessPrivileges === 'limited'
        ? 'limited'
        : 'granted';
    return { permission, canAskAgain: response.canAskAgain };
  }
);

/** MediaStore videos and music (when allowed) plus every added folder, then keeps the thumbnail cache under its cap. */
export const scanLibrary = createAsyncThunk(
  'library/scan',
  async (options: void | { force?: boolean; forcePrune?: boolean }, { getState }) => {
    const { library } = getState() as { library: LibraryState };
    const syncOptions = {
      // Limited access lists only the selected files, so absent ones are not deleted ones.
      prune: library.permission === 'granted',
      force: typeof options === 'object' && options.forcePrune === true,
    };
    const warnings: string[] = [];
    if (library.permission !== 'denied') {
      try {
        await syncScannedVideos(await VlcPlayer.scanVideos(), syncOptions);
      } catch (error) {
        // Audio and folders must still scan when the video scan fails.
        console.warn('[library] video scan failed', error);
        warnings.push(`Videos could not be scanned (${messageOf(error, 'unknown error')})`);
      }
      try {
        await syncScannedAudio(await VlcPlayer.scanAudio(), syncOptions);
      } catch (error) {
        // Audio access can be refused on its own; the video library must still scan.
        console.warn('[library] audio scan failed', error);
        warnings.push(`Music could not be scanned (${messageOf(error, 'unknown error')})`);
      }
    }
    let failedFolders = 0;
    for (const source of await listFolderSources()) {
      try {
        await syncFolderVideos(source.id, await VlcPlayer.scanFolder(source.treeUri), { force: syncOptions.force });
      } catch (error) {
        // One unreadable folder must not fail the whole scan; Settings shows the error.
        failedFolders++;
        await markFolderScanFailed(source.id, messageOf(error, 'Scan failed'));
      }
    }
    if (failedFolders > 0) warnings.push(`${failedFolders} extra folder${failedFolders === 1 ? '' : 's'} could not be scanned`);
    await VlcPlayer.trimThumbnailCache(THUMBNAIL_CACHE_MAX_BYTES).catch(() => 0);
    return {
      videoCount: await countVideos(),
      trackCount: await countTracks(),
      scannedAt: Date.now(),
      warning: warnings.length ? warnings.join('. ') : null,
    };
  },
  {
    condition: (options, { getState }) => {
      const { library } = getState() as { library: LibraryState };
      if (library.scanStatus === 'scanning' || library.permission === 'unknown') return false;
      const force = typeof options === 'object' && options.force === true;
      return force || !library.lastScanAt || Date.now() - library.lastScanAt > RESCAN_MIN_INTERVAL_MS;
    },
  }
);

/** Recounts after rows changed without a scan. */
export const refreshLibraryCounts = createAsyncThunk('library/counts', async () => ({
  videoCount: await countVideos(),
  trackCount: await countTracks(),
}));

/** Opens the folder picker, saves the folder and scans it. Resolves null when cancelled. */
export const pickAndAddFolder = createAsyncThunk('library/addFolder', async () => {
  const picked = await VlcPlayer.pickFolder();
  if (!picked) return null;
  const id = await addFolderSource(picked.uri, picked.name);
  try {
    const count = await syncFolderVideos(id, await VlcPlayer.scanFolder(picked.uri));
    return { name: picked.name, count };
  } catch (error) {
    // The folder stays added with its error visible in Settings; the caller also gets the failure.
    const message = messageOf(error, 'Scan failed');
    await markFolderScanFailed(id, message);
    throw new Error(`Added “${picked.name}”, but it could not be scanned: ${message}`);
  }
});

export const removeFolder = createAsyncThunk('library/removeFolder', async (source: FolderSource) => {
  await removeFolderSource(source.id);
  await VlcPlayer.releaseFolder(source.treeUri).catch(() => undefined);
});

const librarySlice = createSlice({
  name: 'library',
  initialState,
  reducers: {
    libraryChanged(state) {
      state.version += 1;
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(resolveLibraryPermission.fulfilled, (state, action) => {
        state.permission = action.payload.permission;
        state.canAskAgain = action.payload.canAskAgain;
      })
      .addCase(resolveLibraryPermission.rejected, (state) => {
        state.permission = 'denied';
      })
      .addCase(scanLibrary.pending, (state) => {
        state.scanStatus = 'scanning';
        state.scanError = null;
        state.scanWarning = null;
      })
      .addCase(scanLibrary.fulfilled, (state, action) => {
        state.scanStatus = 'idle';
        state.lastScanAt = action.payload.scannedAt;
        state.scanWarning = action.payload.warning;
        state.videoCount = action.payload.videoCount;
        state.trackCount = action.payload.trackCount;
        state.version += 1;
      })
      .addCase(scanLibrary.rejected, (state, action) => {
        state.scanStatus = 'error';
        state.scanError = action.error.message ?? 'Could not scan videos';
      })
      .addCase(refreshLibraryCounts.fulfilled, (state, action) => {
        state.videoCount = action.payload.videoCount;
        state.trackCount = action.payload.trackCount;
      })
      .addCase(pickAndAddFolder.fulfilled, (state, action) => {
        if (action.payload) state.version += 1;
      })
      .addCase(pickAndAddFolder.rejected, (state) => {
        // The folder row may have been saved before the scan failed.
        state.version += 1;
      })
      .addCase(removeFolder.fulfilled, (state) => {
        state.version += 1;
      });
  },
});

export const { libraryChanged } = librarySlice.actions;
export default librarySlice.reducer;
