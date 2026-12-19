import type { LibraryVideo } from '@/db';

import { RenameSheet } from './rename-sheet';
import type { useMediaOpsUi } from './use-media-ops-ui';
import { VideoActionsSheet } from './video-actions-sheet';

type VideoOpsSheetsProps = {
  ui: ReturnType<typeof useMediaOpsUi<LibraryVideo>>;
  onToggleFavorite: (video: LibraryVideo) => void;
};

/** The row menu and rename sheet for a video list, driven by useMediaOpsUi. */
export function VideoOpsSheets({ ui, onToggleFavorite }: VideoOpsSheetsProps) {
  const { closeMenu } = ui;
  return (
    <>
      <VideoActionsSheet
        video={ui.menuItem}
        canRename={ui.canRename}
        canDelete={ui.canDelete}
        onClose={closeMenu}
        onRename={ui.startRename}
        onDelete={ui.deleteFromMenu}
        onToggleFavorite={(video) => {
          onToggleFavorite(video);
          closeMenu();
        }}
      />
      <RenameSheet {...ui.renameSheet} />
    </>
  );
}
