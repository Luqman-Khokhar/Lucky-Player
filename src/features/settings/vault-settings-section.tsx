import { useRouter } from 'expo-router';
import { Pressable, StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { Icon } from '@/components/ui/icon';
import { Radius, Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';

import { SettingsSection } from './settings-section';

export function VaultSettingsSection() {
  const theme = useTheme();
  const router = useRouter();

  return (
    <SettingsSection title="Privacy">
      <Pressable
        accessibilityRole="button"
        accessibilityLabel="Vault, encrypted files behind their own lock"
        onPress={() => router.push('/vault')}
        style={({ pressed }) => [styles.row, pressed && { backgroundColor: theme.accentSoft }]}>
        <Icon name="lock" size={24} color={theme.accentText} />
        <View style={styles.text}>
          <ThemedText type="smallBold">Vault</ThemedText>
          <ThemedText type="caption" themeColor="textTertiary">
            Encrypted files behind their own lock
          </ThemedText>
        </View>
        <Icon name="chevron_right" size={22} color={theme.textSecondary} />
      </Pressable>
    </SettingsSection>
  );
}

const styles = StyleSheet.create({
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Spacing.three,
    minHeight: 48,
    paddingVertical: Spacing.two,
    paddingHorizontal: Spacing.two,
    marginHorizontal: -Spacing.two,
    borderRadius: Radius.md,
  },
  text: {
    flex: 1,
    gap: Spacing.half,
  },
});
