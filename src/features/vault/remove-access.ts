import * as MediaLibrary from 'expo-media-library';
import { PermissionsAndroid, Platform } from 'react-native';

import Vault, { type VaultFile } from '@modules/vault';

import { mediaKind } from './vault-media-kind';

const PERMISSIONS = { image: 'photo', video: 'video', audio: 'audio' } as const;

/**
 * Asks for the access removing needs. Android 8 and 9 cannot write without storage access. Later versions can, but
 * only see other apps' copies with media access. `canCheck` is false when some copies could go unnoticed.
 */
export async function requestRemoveAccess(files: VaultFile[]): Promise<{ canWrite: boolean; canCheck: boolean }> {
  try {
    if (Platform.OS === 'android' && Platform.Version < 29) {
      Vault.expectSystemDialog();
      const result = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.WRITE_EXTERNAL_STORAGE);
      const granted = result === PermissionsAndroid.RESULTS.GRANTED;
      return { canWrite: granted, canCheck: granted };
    }
    const kinds = new Set(files.map((file) => mediaKind(file.mimeType)).filter((kind) => kind !== null));
    if (kinds.size === 0) return { canWrite: true, canCheck: true };
    Vault.expectSystemDialog();
    const permission = await MediaLibrary.requestPermissionsAsync(
      false,
      [...kinds].map((kind) => PERMISSIONS[kind])
    );
    return { canWrite: true, canCheck: permission.granted && permission.accessPrivileges !== 'limited' };
  } catch {
    return { canWrite: true, canCheck: false };
  } finally {
    Vault.systemDialogClosed();
  }
}
