import { useCallback, useMemo, useState } from 'react';

import type { MediaKind } from '@modules/vlc-player';

import { useMediaActions, useMediaCapabilities, type MediaTarget, type RenameSummary } from './use-media-actions';
import { useMediaSelection } from './use-media-selection';

/**
 * Everything a list screen needs for selection, the row menu, rename and delete, in one place.
 * Rows only get selection and menu handlers on phones that can delete or rename (Android 11+).
 * Every handler is stable, so memoized rows stay memoized.
 */
export function useMediaOpsUi<T extends MediaTarget>(kind: MediaKind, items: readonly T[] | null) {
  const { canDelete, canRename } = useMediaCapabilities();
  const enabled = canDelete || canRename;
  const { deleteItems, renameItem } = useMediaActions(kind);
  const selection = useMediaSelection();
  const { toggle, selectAll, clear } = selection;
  const [menuItem, setMenuItem] = useState<T | null>(null);
  const [renameTarget, setRenameTarget] = useState<T | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const selectedItems = useMemo(
    () => (items ? items.filter((item) => selection.selected.has(item.uri)) : []),
    [items, selection.selected]
  );
  const selectableUris = useMemo(
    () => (items ? items.filter((item) => item.source === 'mediastore').map((item) => item.uri) : []),
    [items]
  );

  const runDelete = useCallback(
    async (list: readonly T[]) => {
      const result = await deleteItems(list);
      // Refused at Android's prompt: keep the selection so it can be retried.
      if (result.status === 'cancelled') return;
      setNotice(result.message);
      clear();
    },
    [clear, deleteItems]
  );

  const toggleItem = useCallback((item: T) => toggle(item.uri), [toggle]);
  const closeMenu = useCallback(() => setMenuItem(null), []);
  const closeRename = useCallback(() => setRenameTarget(null), []);
  const extraData = useMemo(() => ({ selected: selection.selected, enabled }), [selection.selected, enabled]);
  const dismissNotice = useCallback(() => setNotice(null), []);

  const startRename = useCallback((item: T) => {
    setMenuItem(null);
    setRenameTarget(item);
  }, []);

  const deleteFromMenu = useCallback(
    (item: T) => {
      setMenuItem(null);
      runDelete([item]);
    },
    [runDelete]
  );

  const rename = useCallback(
    async (item: MediaTarget, baseName: string, extension: string): Promise<RenameSummary> => {
      const result = await renameItem(item, baseName, extension);
      if (result.ok) {
        setNotice(null);
        clear();
      }
      return result;
    },
    [clear, renameItem]
  );

  return {
    enabled,
    canDelete,
    canRename,
    /** Pass as the list's extraData so rows redraw when selection or capabilities change. */
    extraData,
    selection,
    selectedItems,
    /** Spread onto each row. Empty on phones without delete and rename. */
    rowProps: enabled ? { selecting: selection.isSelecting, onToggleSelect: toggleItem, onLongPress: toggleItem, onMore: setMenuItem } : {},
    /** Props for SelectionBar, or null while nothing is selected. */
    bar:
      enabled && selection.isSelecting
        ? {
            count: selectedItems.length,
            allSelected: selectableUris.length > 0 && selectedItems.length >= selectableUris.length,
            onClose: clear,
            onSelectAll: () =>
              selectableUris.length > 0 && selectedItems.length >= selectableUris.length ? clear() : selectAll(selectableUris),
            onRename: canRename && selectedItems.length === 1 ? () => startRename(selectedItems[0]) : undefined,
            onDelete: () => runDelete(selectedItems),
            canDelete,
          }
        : null,
    menuItem,
    closeMenu,
    startRename,
    deleteFromMenu,
    renameSheet: { item: renameTarget, kind, onClose: closeRename, onRename: rename },
    notice: { message: notice, onDismiss: dismissNotice },
  };
}
