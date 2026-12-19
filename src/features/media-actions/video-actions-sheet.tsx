import { BottomSheet } from '@/components/ui/bottom-sheet';
import type { LibraryVideo } from '@/db';
import { SheetAction } from '@/features/audio/sheet-action';

type VideoActionsSheetProps = {
  video: LibraryVideo | null;
  canRename: boolean;
  canDelete: boolean;
  onClose: () => void;
  onRename: (video: LibraryVideo) => void;
  onDelete: (video: LibraryVideo) => void;
  onToggleFavorite: (video: LibraryVideo) => void;
};

const READ_ONLY_HINT = 'Folder was added read-only';

/** The ⋮ menu on a video row. Rename and delete only exist on phones that support them. */
export function VideoActionsSheet({ video, canRename, canDelete, onClose, onRename, onDelete, onToggleFavorite }: VideoActionsSheetProps) {
  const writable = video?.source === 'mediastore';
  return (
    <BottomSheet open={video !== null} title={video?.name ?? ''} onClose={onClose}>
      {video ? (
        <>
          {canRename ? (
            <SheetAction
              icon="edit"
              label="Rename"
              hint={writable ? undefined : READ_ONLY_HINT}
              disabled={!writable}
              onPress={() => onRename(video)}
            />
          ) : null}
          <SheetAction
            icon={video.favorite ? 'heart_minus' : 'heart_plus'}
            label={video.favorite ? 'Remove from favorites' : 'Add to favorites'}
            onPress={() => onToggleFavorite(video)}
          />
          {canDelete ? (
            <SheetAction
              icon="delete"
              label="Delete from device"
              hint={writable ? 'Deletes the file permanently' : READ_ONLY_HINT}
              disabled={!writable}
              destructive
              onPress={() => onDelete(video)}
            />
          ) : null}
        </>
      ) : null}
    </BottomSheet>
  );
}
