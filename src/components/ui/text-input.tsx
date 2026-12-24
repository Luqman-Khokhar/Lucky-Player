import { StyleSheet, TextInput, View, type TextInputProps } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { Radius, Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';

type TextFieldProps = Pick<
  TextInputProps,
  'value' | 'onChangeText' | 'placeholder' | 'autoFocus' | 'autoCapitalize' | 'maxLength' | 'editable' | 'onSubmitEditing' | 'returnKeyType' | 'selectTextOnFocus' | 'secureTextEntry' | 'keyboardType'
> & {
  label: string;
  /** Shown under the field in the danger color with an icon-free text prefix, and read out with the field. */
  error?: string | null;
  hint?: string;
};

/** A labelled single-line field styled like SearchField. The error is read by screen readers as the field's hint. */
export function TextField({ label, error, hint, editable = true, ...input }: TextFieldProps) {
  const theme = useTheme();

  return (
    <View style={styles.wrap}>
      <ThemedText type="small" themeColor="textSecondary" style={styles.label}>
        {label}
      </ThemedText>
      <TextInput
        {...input}
        editable={editable}
        accessibilityLabel={label}
        accessibilityHint={error ?? hint}
        placeholderTextColor={theme.textSecondary}
        autoCorrect={false}
        style={[
          styles.input,
          {
            color: theme.text,
            backgroundColor: theme.backgroundElement,
            borderColor: error ? theme.danger : theme.border,
          },
          !editable && styles.disabled,
        ]}
      />
      {error ? (
        <ThemedText type="small" accessibilityLiveRegion="polite" style={{ color: theme.danger }}>
          Error: {error}
        </ThemedText>
      ) : hint ? (
        <ThemedText type="small" themeColor="textSecondary">
          {hint}
        </ThemedText>
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  wrap: {
    gap: Spacing.one,
  },
  label: {
    fontWeight: 600,
  },
  input: {
    minHeight: 50,
    fontSize: 16,
    paddingHorizontal: Spacing.three,
    paddingVertical: Spacing.two,
    borderRadius: Radius.md,
    borderWidth: StyleSheet.hairlineWidth,
  },
  disabled: {
    opacity: 0.5,
  },
});
