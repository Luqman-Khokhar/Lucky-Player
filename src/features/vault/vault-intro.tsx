import { StateView } from '@/components/ui/state-view';

export function VaultIntro({ onStart }: { onStart: () => void }) {
  return (
    <StateView
      icon="lock"
      title="A private place for your files"
      message="Vault files are encrypted and stay on this phone. It has its own PIN or password, which is never stored: if you lose it and the recovery code, the files are gone. Uninstalling the app or clearing its data erases the vault."
      action={{ label: 'Set up vault', onPress: onStart }}
    />
  );
}
