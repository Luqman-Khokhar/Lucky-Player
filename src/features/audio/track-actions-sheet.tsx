import { BottomSheet } from '@/components/ui/bottom-sheet';
import type { LibraryTrack } from '@/db';

import { SheetAction } from './sheet-action';

type TrackActionsSheetProps = {
  track: LibraryTrack | null;
  onClose: () => void;
  onPlayNext: (track: LibraryTrack) => void;
  onAddToQueue: (track: LibraryTrack) => void;
  onAddToPlaylist: (track: LibraryTrack) => void;
  onToggleFavorite: (track: LibraryTrack) => void;
  /** Rename and delete from the device; omitted on phones that cannot do either. */
  fileActions?: {
    canRename: boolean;
    canDelete: boolean;
    onRename: (track: LibraryTrack) => void;
    onDelete: (track: LibraryTrack) => void;
  };
  /** Playlist screens only: drops the track from the playlist and leaves the file alone. */
  onRemoveFromPlaylist?: (track: LibraryTrack) => void;
};

const READ_ONLY_HINT = 'Folder was added read-only';

/** The ⋮ menu on a track row. */
export function TrackActionsSheet({
  track,
  onClose,
  onPlayNext,
  onAddToQueue,
  onAddToPlaylist,
  onToggleFavorite,
  fileActions,
  onRemoveFromPlaylist,
}: TrackActionsSheetProps) {
  const writable = track?.source === 'mediastore';
  return (
    <BottomSheet open={track !== null} title={track?.title ?? ''} onClose={onClose}>
      {track ? (
        <>
          <SheetAction
            icon="playlist_play"
            label="Play next"
            hint="Right after the track playing now"
            onPress={() => onPlayNext(track)}
          />
          <SheetAction icon="queue_music" label="Add to queue" hint="At the end" onPress={() => onAddToQueue(track)} />
          <SheetAction icon="playlist_add" label="Add to playlist" onPress={() => onAddToPlaylist(track)} />
          <SheetAction
            icon={track.favorite ? 'heart_minus' : 'heart_plus'}
            label={track.favorite ? 'Remove from favorites' : 'Add to favorites'}
            onPress={() => onToggleFavorite(track)}
          />
          {onRemoveFromPlaylist ? (
            <SheetAction
              icon="playlist_remove"
              label="Remove from playlist"
              hint="The file stays on your phone"
              onPress={() => onRemoveFromPlaylist(track)}
            />
          ) : null}
          {fileActions?.canRename ? (
            <SheetAction
              icon="edit"
              label="Rename"
              hint={writable ? undefined : READ_ONLY_HINT}
              disabled={!writable}
              onPress={() => fileActions.onRename(track)}
            />
          ) : null}
          {fileActions?.canDelete ? (
            <SheetAction
              icon="delete"
              label="Delete from device"
              hint={writable ? 'Deletes the file permanently' : READ_ONLY_HINT}
              disabled={!writable}
              destructive
              onPress={() => fileActions.onDelete(track)}
            />
          ) : null}
        </>
      ) : null}
    </BottomSheet>
  );
}
