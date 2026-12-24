import { useState } from 'react';
import { ActivityIndicator, StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { Button } from '@/components/ui/button';
import { Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';
import { VaultImageView, type VaultFile, type VaultImageState } from '@modules/vault';

export function VaultImage({ file }: { file: VaultFile }) {
  const theme = useTheme();
  const [state, setState] = useState<VaultImageState>('loading');
  // Remounts the native view to try again.
  const [attempt, setAttempt] = useState(0);

  return (
    <View style={styles.stage}>
      <View style={styles.stage} accessible accessibilityRole="image" accessibilityLabel={file.name}>
        <VaultImageView
          key={attempt}
          fileId={file.id}
          style={styles.stage}
          onState={(event) => setState(event.nativeEvent.state)}
        />
      </View>
      {state === 'loading' ? (
        <View style={styles.cover} pointerEvents="none">
          <ActivityIndicator color={theme.playerAccent} accessibilityLabel="Opening picture" />
        </View>
      ) : null}
      {state === 'error' ? (
        <View style={styles.cover} accessibilityLiveRegion="polite">
          <ThemedText type="small" style={{ color: theme.playerText }}>
            This picture could not be shown. Export it to open it in another app.
          </ThemedText>
          <Button
            label="Try again"
            variant="secondary"
            onPress={() => {
              setState('loading');
              setAttempt((value) => value + 1);
            }}
          />
        </View>
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  stage: {
    flex: 1,
  },
  cover: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    bottom: 0,
    alignItems: 'center',
    justifyContent: 'center',
    gap: Spacing.three,
    padding: Spacing.four,
  },
});
