import { requireNativeModule, type NativeModule } from 'expo';

export type SecretKind = 'pin' | 'password';

export type BiometricState = {
  availability: 'available' | 'none_enrolled' | 'no_hardware' | 'unavailable';
  enabled: boolean;
  /** Turned off because the phone's fingerprints changed; the PIN is needed to turn it on again. */
  invalidated: boolean;
};

export type VaultStatus = {
  exists: boolean;
  unlocked: boolean;
  secretKind: SecretKind | null;
  hasRecovery: boolean;
  timeoutSec: number;
  /** Time left before another PIN attempt is allowed. */
  lockoutMs: number;
  biometric: BiometricState;
};

export type VaultAttempt = { ok: boolean; lockoutMs: number };

export type VaultFile = { id: string; name: string; mimeType: string; size: number; addedAt: number };

export type TransferProgress = {
  kind: 'import' | 'export' | 'remove';
  /** Position of the current file, from 0. */
  index: number;
  count: number;
  bytes: number;
  /** Size of the current file, or -1 when its source does not say. */
  total: number;
};

export type ImportResult = { imported: string[]; failed: { name: string; message: string }[]; cancelled: boolean };

export type ExportResult = { exported: number; failed: string[]; cancelled: boolean };

/** A vault file and the full path of its copy outside the vault. */
export type OutsideFile = { name: string; path: string };

/** `existing` files were not written again and stay in the vault. */
export type RemoveResult = {
  removed: OutsideFile[];
  existing: OutsideFile[];
  failed: { name: string; message: string }[];
  cancelled: boolean;
};

/** A picked file that was copied into the vault. `kind` is null when the app cannot remove the original. */
export type Original = {
  uri: string;
  name: string;
  size: number;
  kind: 'images' | 'video' | 'audio' | null;
  mediaUri: string | null;
};

type VaultEvents = {
  onLock: () => void;
  onProgress: (progress: TransferProgress) => void;
};

declare class VaultModule extends NativeModule<VaultEvents> {
  getStatus(): Promise<VaultStatus>;
  generateRecoveryCode(): Promise<string>;
  /** Creates the vault and leaves it unlocked. */
  create(secret: string, recoveryCode: string | null): Promise<void>;
  unlock(secret: string): Promise<VaultAttempt>;
  recover(recoveryCode: string, nextSecret: string): Promise<VaultAttempt>;
  changeSecret(current: string, next: string): Promise<VaultAttempt>;
  /** Needs the PIN, then a fingerprint. Rejects with ERR_CANCELLED when the prompt is dismissed. */
  enableBiometric(secret: string): Promise<VaultAttempt>;
  unlockBiometric(): Promise<void>;
  disableBiometric(): Promise<void>;
  setAutoLock(seconds: number): Promise<void>;
  /** Erases the vault and everything in it. */
  reset(): Promise<void>;
  listFiles(): Promise<VaultFile[]>;
  /** Resolves the picked document uris, none when cancelled. */
  pickFiles(): Promise<string[]>;
  /** Copies each file in and verifies it by decrypting it. Originals are not touched. */
  importFiles(uris: string[]): Promise<ImportResult>;
  pickExportFolder(): Promise<string | null>;
  exportFiles(ids: string[], folder: string): Promise<ExportResult>;
  /** Saves each file back to the phone, verifies it, and only then drops it from the vault. */
  removeFiles(ids: string[]): Promise<RemoveResult>;
  deleteFiles(ids: string[]): Promise<void>;
  findOriginals(uris: string[]): Promise<Original[]>;
  stillPresent(uris: string[]): Promise<string[]>;
  cancelTransfer(): void;
  /** Call around an Android prompt, so that going behind it does not lock the vault. */
  expectSystemDialog(): void;
  systemDialogClosed(): void;
  lock(): void;
  /** Restarts the inactivity timer. */
  touch(): void;
  setSecure(secure: boolean): Promise<void>;
}

export default requireNativeModule<VaultModule>('Vault');
