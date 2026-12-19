import { StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { IconButton } from '@/components/ui/icon-button';
import { Radius, Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';

type MediaOpNoticeProps = { message: string | null; onDismiss: () => void };

/** One-line result of a delete or rename (for example a partial failure), until dismissed. */
export function MediaOpNotice({ message, onDismiss }: MediaOpNoticeProps) {
  const theme = useTheme();
  if (!message) return null;

  return (
    <View style={[styles.notice, { backgroundColor: theme.backgroundElement, borderColor: theme.border }]} accessibilityLiveRegion="polite">
      <ThemedText type="small" style={styles.text}>
        {message}
      </ThemedText>
      <IconButton icon="close" label="Dismiss message" color={theme.textSecondary} pressedColor={theme.backgroundSelected} onPress={onDismiss} />
    </View>
  );
}

const styles = StyleSheet.create({
  notice: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Spacing.two,
    marginHorizontal: Spacing.three,
    marginBottom: Spacing.two,
    paddingLeft: Spacing.three,
    paddingRight: Spacing.one,
    borderRadius: Radius.md,
    borderWidth: StyleSheet.hairlineWidth,
  },
  text: {
    flex: 1,
    paddingVertical: Spacing.two,
  },
});
