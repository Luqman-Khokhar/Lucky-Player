import { useState } from 'react';

import { StateView } from '@/components/ui/state-view';

import { useVault } from './use-vault';
import { VaultFrame } from './vault-frame';
import { VaultHome } from './vault-home';
import { VaultIntro } from './vault-intro';
import { VaultSetup } from './vault-setup';
import { VaultUnlock } from './vault-unlock';

/** One route that shows whatever the vault's state allows, so no link can skip the lock. */
export function VaultScreen() {
  const { status, error, refresh } = useVault();
  const [settingUp, setSettingUp] = useState(false);

  const done = () => {
    setSettingUp(false);
    void refresh();
  };

  if (!status) {
    return (
      <VaultFrame title="Vault">
        {error ? (
          <StateView icon="error" title="Vault unavailable" message={error} action={{ label: 'Try again', onPress: refresh }} />
        ) : (
          <StateView loading title="Opening vault" />
        )}
      </VaultFrame>
    );
  }

  if (status.unlocked) return <VaultHome />;
  if (status.exists) return <VaultUnlock status={status} onDone={done} onRefresh={refresh} />;
  if (settingUp) return <VaultSetup onDone={done} />;

  return (
    <VaultFrame title="Vault">
      <VaultIntro onStart={() => setSettingUp(true)} />
    </VaultFrame>
  );
}
