import { useEffect } from 'react';
import { AccessibilityInfo, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { ThemedText } from '@/components/themed-text';
import { Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';

import { IconButton } from './icon-button';

type SelectionBarProps = {
  count: number;
  allSelected: boolean;
  onClose: () => void;
  onSelectAll: () => void;
  /** Omit to hide Rename. Only offered for exactly one selected item. */
  onRename?: () => void;
  /** Omit to hide Delete. */
  onDelete?: () => void;
  /** Omit to hide Remove from Vault. */
  onRemove?: () => void;
  /** Omit to hide More. */
  onMore?: () => void;
  /** Omit to hide Export. */
  onExport?: () => void;
  /** Hides Delete when the phone cannot delete. */
  canDelete?: boolean;
};

/** Takes the place of ScreenHeader while items are selected. No motion, so nothing to reduce. */
export function SelectionBar({ count, allSelected, onClose, onSelectAll, onRename, onDelete, onRemove, onMore, onExport, canDelete = true }: SelectionBarProps) {
  const theme = useTheme();
  const insets = useSafeAreaInsets();
  const label = `${count} selected`;

  useEffect(() => {
    AccessibilityInfo.announceForAccessibility(label);
  }, [label]);

  return (
    <View
      style={[
        styles.bar,
        { paddingTop: insets.top + Spacing.two, paddingLeft: insets.left + Spacing.two, paddingRight: insets.right + Spacing.two },
      ]}>
      <IconButton icon="close" label="Cancel selection" color={theme.text} pressedColor={theme.backgroundSelected} onPress={onClose} />
      <ThemedText type="subtitle" accessibilityRole="header" accessibilityLiveRegion="polite" numberOfLines={1} style={styles.title}>
        {label}
      </ThemedText>
      <IconButton
        icon={allSelected ? 'deselect' : 'select_all'}
        label={allSelected ? 'Unselect all' : 'Select all'}
        color={theme.text}
        pressedColor={theme.backgroundSelected}
        onPress={onSelectAll}
      />
      {onExport ? (
        <IconButton icon="download" label="Export" color={theme.text} pressedColor={theme.backgroundSelected} onPress={onExport} />
      ) : null}
      {onRename && count === 1 ? (
        <IconButton icon="edit" label="Rename" color={theme.text} pressedColor={theme.backgroundSelected} onPress={onRename} />
      ) : null}
      {onRemove ? (
        <IconButton icon="unarchive" label="Remove from Vault" color={theme.text} pressedColor={theme.backgroundSelected} onPress={onRemove} />
      ) : null}
      {onMore ? (
        <IconButton icon="more_vert" label="More actions" color={theme.text} pressedColor={theme.backgroundSelected} onPress={onMore} />
      ) : null}
      {canDelete && onDelete ? (
        <IconButton
          icon="delete"
          label={count === 1 ? 'Delete 1 selected item' : `Delete ${count} selected items`}
          color={theme.danger}
          pressedColor={theme.dangerSoft}
          onPress={onDelete}
        />
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  bar: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Spacing.one,
    paddingBottom: Spacing.three,
  },
  title: {
    flex: 1,
    paddingHorizontal: Spacing.one,
  },
});
