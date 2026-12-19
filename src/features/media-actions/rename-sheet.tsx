import { useState } from 'react';
import { StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { BottomSheet } from '@/components/ui/bottom-sheet';
import { Button } from '@/components/ui/button';
import { Icon } from '@/components/ui/icon';
import { TextField } from '@/components/ui/text-input';
import { Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';
import type { MediaKind } from '@modules/vlc-player';

import type { MediaTarget, RenameSummary } from './use-media-actions';
import { allowedExtensions, splitFileName, validateRename } from './rename-rules';

type RenameSheetProps = {
  item: MediaTarget | null;
  kind: MediaKind;
  onClose: () => void;
  onRename: (item: MediaTarget, baseName: string, extension: string) => Promise<RenameSummary>;
};

/** Edits a file's name and extension. The music title shown in lists comes from tags and does not change. */
export function RenameSheet({ item, kind, onClose, onRename }: RenameSheetProps) {
  return (
    <BottomSheet open={item !== null} title="Rename" onClose={onClose}>
      {item ? <RenameForm key={item.uri} item={item} kind={kind} onClose={onClose} onRename={onRename} /> : null}
    </BottomSheet>
  );
}

function RenameForm({ item, kind, onClose, onRename }: Omit<RenameSheetProps, 'item'> & { item: MediaTarget }) {
  const theme = useTheme();
  const original = splitFileName(item.name);
  const [base, setBase] = useState(original.base);
  const [extension, setExtension] = useState(original.extension);
  const [saving, setSaving] = useState(false);
  const [serverError, setServerError] = useState<{ field: 'name' | 'extension' | null; message: string } | null>(null);
  const [savedAs, setSavedAs] = useState<string | null>(null);

  const check = validateRename(kind, base, extension);
  const changed = base.trim() !== original.base || extension.trim().toLowerCase() !== original.extension.toLowerCase();
  const extensionChanged = extension.trim().toLowerCase() !== original.extension.toLowerCase();
  const nameError = serverError?.field === 'name' ? serverError.message : !check.ok && check.field === 'name' && base !== original.base ? check.message : null;
  const extensionError =
    serverError?.field === 'extension' ? serverError.message : !check.ok && check.field === 'extension' ? check.message : null;

  const save = async () => {
    if (!check.ok || saving) return;
    setSaving(true);
    setServerError(null);
    const result = await onRename(item, check.base, check.extension);
    setSaving(false);
    if (!result.ok) {
      setServerError({ field: result.field, message: result.message });
    } else if (result.renamedTo) {
      setSavedAs(result.name);
    } else {
      onClose();
    }
  };

  if (savedAs) {
    return (
      <View style={styles.form}>
        <ThemedText accessibilityLiveRegion="polite">Saved as {savedAs}</ThemedText>
        <ThemedText type="small" themeColor="textSecondary">
          The phone changed the name slightly to keep it valid.
        </ThemedText>
        <Button label="Done" onPress={onClose} />
      </View>
    );
  }

  return (
    <View style={styles.form}>
      <TextField
        label="Name"
        value={base}
        onChangeText={(value) => {
          setBase(value);
          setServerError(null);
        }}
        error={nameError}
        autoFocus
        selectTextOnFocus
        editable={!saving}
        returnKeyType="done"
        onSubmitEditing={save}
      />
      <TextField
        label="Extension"
        value={extension}
        onChangeText={(value) => {
          setExtension(value);
          setServerError(null);
        }}
        error={extensionError}
        hint={`Allowed: ${allowedExtensions(kind).join(', ')}`}
        autoCapitalize="none"
        editable={!saving}
        returnKeyType="done"
        onSubmitEditing={save}
      />
      {extensionChanged ? (
        <View style={styles.warning} accessibilityLiveRegion="polite">
          <Icon name="warning" size={20} color={theme.warning} />
          <ThemedText type="small" style={styles.warningText}>
            Warning: changing the extension does not convert the file, and other apps may no longer open it.
          </ThemedText>
        </View>
      ) : null}
      {kind === 'audio' ? (
        <ThemedText type="small" themeColor="textSecondary">
          Only the file name changes. The title in your music list comes from the track&apos;s tags.
        </ThemedText>
      ) : null}
      <Button
        label={saving ? 'Saving…' : 'Save'}
        disabled={!check.ok || !changed || saving}
        onPress={save}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  form: {
    gap: Spacing.three,
    paddingHorizontal: Spacing.four,
    paddingTop: Spacing.three,
    paddingBottom: Spacing.two,
  },
  warning: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    gap: Spacing.two,
  },
  warningText: {
    flex: 1,
  },
});
