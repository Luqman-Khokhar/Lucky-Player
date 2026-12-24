import { FlashList } from '@shopify/flash-list';
import { useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { ThemedView } from '@/components/themed-view';
import { IconButton } from '@/components/ui/icon-button';
import { ScreenHeader } from '@/components/ui/screen-header';
import { SelectionBar } from '@/components/ui/selection-bar';
import { StateView } from '@/components/ui/state-view';
import { MaxContentWidth, Spacing } from '@/constants/theme';
import { useMediaSelection } from '@/features/media-actions/use-media-selection';
import { useGoBack } from '@/hooks/use-go-back';
import { useTheme } from '@/hooks/use-theme';
import Vault, { type VaultFile } from '@modules/vault';

import { vaultErrorMessage } from './use-vault';
import { useVaultFiles } from './use-vault-files';
import { useVaultTransfers } from './use-vault-transfers';
import { VaultFileRow } from './vault-file-row';
import { DeleteSheet, OriginalsSheet } from './vault-home-sheets';
import { mediaKind } from './vault-media-kind';
import { MoreSheet, RemovalSheet, RemoveSheet } from './vault-remove-sheets';
import { VaultStatusCard } from './vault-status-card';
import { VaultViewer } from './vault-viewer';

function touch() {
  Vault.touch();
  return false;
}

export function VaultHome() {
  const theme = useTheme();
  const router = useRouter();
  const goBack = useGoBack();
  const insets = useSafeAreaInsets();
  const { files, error, reload } = useVaultFiles();
  const transfers = useVaultTransfers(reload);
  const selection = useMediaSelection();
  const [confirming, setConfirming] = useState(false);
  const [more, setMore] = useState(false);
  const [removing, setRemoving] = useState<VaultFile[] | null>(null);
  const [deleteError, setDeleteError] = useState<string | null>(null);

  const [viewing, setViewing] = useState<VaultFile | null>(null);
  const closeViewer = useCallback(() => setViewing(null), []);

  // Leaving the screen closes what is open, which stops playback.
  useFocusEffect(useCallback(() => closeViewer, [closeViewer]));

  const open = (file: VaultFile) => {
    if (selection.isSelecting || !mediaKind(file.mimeType)) selection.toggle(file.id);
    else setViewing(file);
  };

  const chosen = files?.filter((file) => selection.selected.has(file.id)) ?? [];
  const allSelected = !!files && files.length > 0 && chosen.length === files.length;

  const deleteChosen = async () => {
    setConfirming(false);
    try {
      await Vault.deleteFiles(chosen.map((file) => file.id));
      setDeleteError(null);
    } catch (reason) {
      setDeleteError(vaultErrorMessage(reason));
    }
    selection.clear();
    void reload();
  };

  const exportChosen = () => {
    setMore(false);
    selection.clear();
    void transfers.exportFiles(chosen);
  };

  const removeConfirmed = () => {
    const picked = removing ?? [];
    setRemoving(null);
    selection.clear();
    void transfers.removeFiles(picked);
  };

  const header = selection.isSelecting ? (
    <SelectionBar
      count={selection.count}
      allSelected={allSelected}
      onClose={selection.clear}
      onSelectAll={() => (allSelected ? selection.clear() : selection.selectAll(files?.map((file) => file.id) ?? []))}
      // One operation at a time: the running one has the vault to itself.
      onRemove={transfers.busy ? undefined : () => setRemoving(chosen)}
      onMore={transfers.busy ? undefined : () => setMore(true)}
    />
  ) : (
    <ScreenHeader
      title="Vault"
      onBack={goBack}
      actions={
        <>
          <IconButton
            icon="add"
            label="Add files"
            color={theme.text}
            pressedColor={theme.backgroundSelected}
            disabled={transfers.busy}
            onPress={transfers.add}
          />
          <IconButton icon="lock" label="Lock vault" color={theme.text} pressedColor={theme.backgroundSelected} onPress={() => Vault.lock()} />
          <IconButton
            icon="settings"
            label="Vault settings"
            disabled={transfers.busy}
            color={theme.text}
            pressedColor={theme.backgroundSelected}
            onPress={() => router.push('/vault/settings')}
          />
        </>
      }
    />
  );

  return (
    <ThemedView style={styles.root} onStartShouldSetResponderCapture={touch}>
      {/* Hidden from screen readers while the viewer covers it. */}
      <View style={styles.root} importantForAccessibility={viewing ? 'no-hide-descendants' : 'auto'}>
      {header}
      <View style={styles.column}>
        <VaultStatusCard
          busy={transfers.busy}
          progress={transfers.progress}
          notice={deleteError ? { title: 'Could not delete', lines: [deleteError] } : transfers.notice}
          onDismiss={() => {
            setDeleteError(null);
            transfers.dismissNotice();
          }}
        />
        {error ? (
          <StateView icon="error" title="Could not read the vault" message={error} action={{ label: 'Try again', onPress: reload }} />
        ) : !files ? (
          <StateView loading title="Opening vault" />
        ) : files.length === 0 ? (
          <StateView
            icon="folder_open"
            title="Your vault is empty"
            message="Add photos, videos, music or documents. They are copied in and encrypted."
            action={transfers.busy ? undefined : { label: 'Add files', onPress: transfers.add }}
          />
        ) : (
          <FlashList
            data={files}
            extraData={selection.selected}
            keyExtractor={(file) => file.id}
            onScrollBeginDrag={touch}
            contentContainerStyle={{ paddingBottom: insets.bottom + Spacing.four }}
            renderItem={({ item }) => (
              <VaultFileRow
                file={item}
                selected={selection.selected.has(item.id)}
                selecting={selection.isSelecting}
                onPress={open}
                onLongPress={(file) => selection.toggle(file.id)}
              />
            )}
          />
        )}
      </View>
      </View>
      {viewing ? (
        <VaultViewer
          file={viewing}
          onClose={closeViewer}
          onRemove={
            transfers.busy
              ? undefined
              : (file) => {
                  // Playback stops before the file is moved.
                  closeViewer();
                  setRemoving([file]);
                }
          }
        />
      ) : null}
      <MoreSheet
        open={more}
        onExport={exportChosen}
        onDelete={() => {
          setMore(false);
          setConfirming(true);
        }}
        onClose={() => setMore(false)}
      />
      <RemoveSheet open={removing !== null} count={removing?.length ?? 0} onConfirm={removeConfirmed} onClose={() => setRemoving(null)} />
      <RemovalSheet removal={transfers.removal} onClose={transfers.dismissRemoval} />
      <DeleteSheet open={confirming} count={chosen.length} onConfirm={deleteChosen} onClose={() => setConfirming(false)} />
      <OriginalsSheet
        open={transfers.originals.length > 0}
        removable={transfers.removable}
        fixed={transfers.fixed}
        onRemove={transfers.removeOriginals}
        onKeep={transfers.keepOriginals}
      />
    </ThemedView>
  );
}

const styles = StyleSheet.create({
  root: {
    flex: 1,
  },
  column: {
    flex: 1,
    width: '100%',
    maxWidth: MaxContentWidth,
    alignSelf: 'center',
    paddingHorizontal: Spacing.three,
  },
});
