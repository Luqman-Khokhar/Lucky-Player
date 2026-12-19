import { StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { Button } from '@/components/ui/button';
import { Radius, Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';

type QueryErrorBannerProps = { message: string; onRetry: () => void };

/** Shown above a list that still has (possibly stale) data when a refetch failed. */
export function QueryErrorBanner({ message, onRetry }: QueryErrorBannerProps) {
  const theme = useTheme();

  return (
    <View style={[styles.banner, { backgroundColor: theme.dangerSoft }]} accessibilityRole="alert">
      <ThemedText type="small" style={[styles.text, { color: theme.danger }]}>
        Couldn&apos;t refresh: {message}
      </ThemedText>
      <Button label="Retry" variant="secondary" onPress={onRetry} />
    </View>
  );
}

const styles = StyleSheet.create({
  banner: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Spacing.two,
    marginHorizontal: Spacing.three,
    marginBottom: Spacing.two,
    padding: Spacing.two,
    borderRadius: Radius.md,
  },
  text: {
    flex: 1,
  },
});
