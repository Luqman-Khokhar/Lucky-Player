import type { PropsWithChildren, ReactNode } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { ThemedView } from '@/components/themed-view';
import { ScreenHeader } from '@/components/ui/screen-header';
import { MaxContentWidth, Spacing } from '@/constants/theme';
import { useGoBack } from '@/hooks/use-go-back';
import Vault from '@modules/vault';

type VaultFrameProps = PropsWithChildren<{
  title: string;
  actions?: ReactNode;
  /** Drawn over the whole screen, for bottom sheets. */
  overlay?: ReactNode;
}>;

function touch() {
  Vault.touch();
  return false;
}

/** A vault screen: header, scrolling column, and every touch counting as activity for the auto-lock. */
export function VaultFrame({ title, actions, overlay, children }: VaultFrameProps) {
  const insets = useSafeAreaInsets();
  const goBack = useGoBack();

  return (
    <ThemedView style={styles.root} onStartShouldSetResponderCapture={touch}>
      <ScreenHeader title={title} onBack={goBack} actions={actions} />
      <ScrollView
        keyboardShouldPersistTaps="handled"
        onScrollBeginDrag={touch}
        contentContainerStyle={[styles.content, { paddingBottom: insets.bottom + Spacing.six }]}>
        <View style={styles.column}>{children}</View>
      </ScrollView>
      {overlay}
    </ThemedView>
  );
}

const styles = StyleSheet.create({
  root: {
    flex: 1,
  },
  content: {
    flexGrow: 1,
    paddingHorizontal: Spacing.three,
    alignItems: 'center',
  },
  column: {
    flexGrow: 1,
    width: '100%',
    maxWidth: MaxContentWidth,
    gap: Spacing.three,
  },
});
