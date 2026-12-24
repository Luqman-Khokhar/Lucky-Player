import { requireNativeView } from 'expo';
import type { Ref } from 'react';
import type { NativeSyntheticEvent, StyleProp, ViewStyle } from 'react-native';

export type VaultImageState = 'loading' | 'ready' | 'error';

/** `stopped` is final: the app left the foreground or the vault locked, and the view has let the file go. */
export type VaultMediaState = 'opening' | 'playing' | 'paused' | 'ended' | 'error' | 'stopped';

type VaultImageViewProps = {
  fileId: string;
  style?: StyleProp<ViewStyle>;
  onState?: (event: NativeSyntheticEvent<{ state: VaultImageState }>) => void;
};

export type VaultMediaViewRef = {
  play(): Promise<void>;
  pause(): Promise<void>;
  seekTo(ms: number): Promise<void>;
};

type VaultMediaViewProps = {
  fileId: string;
  ref?: Ref<VaultMediaViewRef>;
  style?: StyleProp<ViewStyle>;
  onState?: (event: NativeSyntheticEvent<{ state: VaultMediaState }>) => void;
  onProgress?: (event: NativeSyntheticEvent<{ position: number; duration: number }>) => void;
};

/** A view shows the one file it was mounted with: give it `key={fileId}`. */
export const VaultImageView = requireNativeView<VaultImageViewProps>('Vault', 'VaultImageView');

export const VaultMediaView = requireNativeView<VaultMediaViewProps>('Vault', 'VaultMediaView');
