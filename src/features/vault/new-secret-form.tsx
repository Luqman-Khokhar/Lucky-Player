import { useState } from 'react';

import { Button } from '@/components/ui/button';
import { SegmentedControl } from '@/components/ui/segmented-control';
import Vault, { type SecretKind } from '@modules/vault';

import { SecretField, secretProblem } from './secret-fields';

type NewSecretFormProps = {
  submitLabel: string;
  busy?: boolean;
  onSubmit: (secret: string) => void;
};

const KINDS: { key: SecretKind; label: string }[] = [
  { key: 'pin', label: 'PIN' },
  { key: 'password', label: 'Password' },
];

/** Choose a PIN or password and type it twice. */
export function NewSecretForm({ submitLabel, busy = false, onSubmit }: NewSecretFormProps) {
  const [kind, setKind] = useState<SecretKind>('pin');
  const [first, setFirst] = useState('');
  const [second, setSecond] = useState('');
  const [tried, setTried] = useState(false);

  const problem = secretProblem(kind, first);
  const mismatch = first === second ? null : 'The two do not match';
  const noun = kind === 'pin' ? 'PIN' : 'password';

  const submit = () => {
    setTried(true);
    if (!problem && !mismatch && !busy) onSubmit(first);
  };

  // Typing is not a touch on the screen, so it is reported to the auto-lock here.
  const type = (set: (value: string) => void) => (value: string) => {
    Vault.touch();
    set(value);
  };

  return (
    <>
      <SegmentedControl
        flush
        label="Kind of lock"
        options={KINDS}
        value={kind}
        onChange={(next) => {
          setKind(next);
          setFirst('');
          setSecond('');
          setTried(false);
        }}
      />
      <SecretField
        label={`New ${noun}`}
        kind={kind}
        value={first}
        onChange={type(setFirst)}
        error={tried ? problem : null}
        hint={kind === 'pin' ? '6 to 12 digits' : '8 or more letters and digits'}
      />
      <SecretField
        label={`Repeat ${noun}`}
        kind={kind}
        value={second}
        onChange={type(setSecond)}
        error={tried && !problem ? mismatch : null}
        onSubmit={submit}
      />
      <Button label={busy ? 'Securing...' : submitLabel} disabled={busy} onPress={submit} />
    </>
  );
}
