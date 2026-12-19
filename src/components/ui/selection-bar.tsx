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
  onDelete: () => void;
  /** Hides Delete when the phone cannot delete. */
  canDelete?: boolean;
};

/** Takes the place of ScreenHeader while items are selected. No motion, so nothing to reduce. */
export function SelectionBar({ count, allSelected, onClose, onSelectAll, onRename, onDelete, canDelete = true }: SelectionBarProps) {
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
        icon="select_all"
        label={allSelected ? 'All selected' : 'Select all'}
        disabled={allSelected}
        color={theme.text}
        pressedColor={theme.backgroundSelected}
        onPress={onSelectAll}
      />
      {onRename && count === 1 ? (
        <IconButton icon="edit" label="Rename" color={theme.text} pressedColor={theme.backgroundSelected} onPress={onRename} />
      ) : null}
      {canDelete ? (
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
