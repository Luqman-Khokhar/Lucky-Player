import { TextField } from '@/components/ui/text-input';
import type { SecretKind } from '@modules/vault';

type SecretFieldProps = {
  label: string;
  kind: SecretKind;
  value: string;
  onChange: (value: string) => void;
  error?: string | null;
  hint?: string;
  onSubmit?: () => void;
};

export function SecretField({ label, kind, value, onChange, error, hint, onSubmit }: SecretFieldProps) {
  return (
    <TextField
      label={label}
      value={value}
      onChangeText={onChange}
      error={error}
      hint={hint}
      secureTextEntry
      autoCapitalize="none"
      keyboardType={kind === 'pin' ? 'number-pad' : 'default'}
      maxLength={kind === 'pin' ? 12 : 64}
      onSubmitEditing={onSubmit}
    />
  );
}

/** Mirrors the native rules, so a weak choice is explained before it is sent. */
export function secretProblem(kind: SecretKind, value: string): string | null {
  if (kind === 'pin') return /^\d{6,12}$/.test(value) ? null : 'Use 6 to 12 digits';
  return /^(?=.*[A-Za-z])[A-Za-z0-9]{8,64}$/.test(value) ? null : 'Use 8 or more letters and digits, with at least one letter';
}
