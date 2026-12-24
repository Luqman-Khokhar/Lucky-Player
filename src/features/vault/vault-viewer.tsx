import { useEffect } from 'react';
import { BackHandler, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { ThemedText } from '@/components/themed-text';
import { IconButton } from '@/components/ui/icon-button';
import { Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';
import type { VaultFile } from '@modules/vault';

import { VaultImage } from './vault-image';
import { mediaKind } from './vault-media-kind';
import { VaultPlayer } from './vault-player';

type VaultViewerProps = {
  file: VaultFile;
  onClose: () => void;
  /** Omit while another file operation is running. */
  onRemove?: (file: VaultFile) => void;
};

/**
 * One file, over the vault list. Not a route on purpose: no link can open it, and it goes when the list goes,
 * which is what happens when the vault locks.
 */
export function VaultViewer({ file, onClose, onRemove }: VaultViewerProps) {
  const theme = useTheme();
  const insets = useSafeAreaInsets();

  useEffect(() => {
    const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
      onClose();
      return true;
    });
    return () => subscription.remove();
  }, [onClose]);

  return (
    <View
      accessibilityViewIsModal
      style={[
        StyleSheet.absoluteFill,
        {
          backgroundColor: theme.playerBackground,
          paddingTop: insets.top,
          paddingBottom: insets.bottom,
          paddingLeft: insets.left,
          paddingRight: insets.right,
        },
      ]}>
      <View style={styles.header}>
        <IconButton icon="arrow_back" label="Back" color={theme.playerText} pressedColor={theme.playerPressed} onPress={onClose} />
        <ThemedText type="smallBold" numberOfLines={1} accessibilityRole="header" style={[styles.title, { color: theme.playerText }]}>
          {file.name}
        </ThemedText>
        {onRemove ? (
          <IconButton
            icon="unarchive"
            label="Remove from Vault"
            color={theme.playerText}
            pressedColor={theme.playerPressed}
            onPress={() => onRemove(file)}
          />
        ) : null}
      </View>
      {mediaKind(file.mimeType) === 'image' ? (
        <VaultImage key={file.id} file={file} />
      ) : (
        <VaultPlayer key={file.id} file={file} onClose={onClose} />
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Spacing.two,
    paddingHorizontal: Spacing.two,
    paddingVertical: Spacing.one,
  },
  title: {
    flex: 1,
  },
});
