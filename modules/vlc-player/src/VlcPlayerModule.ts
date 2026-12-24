import { NativeModule, requireNativeModule } from 'expo';

import type {
  AudioPlaybackState,
  AudioQueueEntry,
  CastControlAction,
  CastPlayback,
  CastState,
  DeviceProfile,
  FolderVideo,
  MediaInfo,
  MediaVolume,
  PickedFolder,
  PickedSubtitle,
  PickedVideo,
  RepeatMode,
  ScannedAudio,
  ScannedVideo,
  SoundEffectsStatus,
  EqualizerInfo,
  DeleteMediaResult,
  MediaCapabilities,
  MediaKind,
  MediaOpErrorCode,
  RenameMediaResult,
} from './VlcPlayer.types';

type VlcPlayerModuleEvents = {
  /** A notification button changed the sound settings; `settings` is the saved settings as JSON. */
  onSoundSettingsChanged: (event: { settings: string }) => void;
  /** Music playback changed: track, position, play state, queue, repeat or shuffle. */
  onAudioStateChanged: (event: { state: AudioPlaybackState }) => void;
  /** Casting started or stopped, a laptop connected or left, the address or code changed. */
  onCastStateChanged: (event: { state: CastState }) => void;
  /** A laptop reported playback, a video started or stopped, or the playing laptop disconnected. */
  onCastPlaybackChanged: (event: { playback: CastPlayback | null }) => void;
};

declare class VlcPlayerModule extends NativeModule<VlcPlayerModuleEvents> {
  /** Every video MediaStore knows about. Rejects with ERR_PERMISSION without video access. */
  scanVideos(): Promise<ScannedVideo[]>;
  /** Every music track MediaStore knows about. Rejects with ERR_PERMISSION without audio access. */
  scanAudio(): Promise<ScannedAudio[]>;

  /**
   * Replaces the music queue (JSON `AudioQueueItem[]`) and starts at `startIndex`.
   * `autoPlay` false loads the track paused, which is how a saved queue comes back after a restart.
   */
  audioSetQueue(queueJson: string, startIndex: number, positionMs: number, autoPlay: boolean): Promise<void>;
  /** Adds tracks (JSON `AudioQueueItem[]`) after the playing one, or at the end. */
  audioQueueAdd(queueJson: string, playNext: boolean): Promise<void>;
  /** Moves a queued track. Both indexes are positions in the play order. */
  audioQueueMove(from: number, to: number): Promise<void>;
  audioQueueRemove(index: number): Promise<void>;
  getAudioQueue(): Promise<AudioQueueEntry[]>;
  audioPlay(): Promise<void>;
  audioPause(): Promise<void>;
  audioToggle(): Promise<void>;
  audioNext(): Promise<void>;
  audioPrevious(): Promise<void>;
  /** Jumps to a track by its index in the queue as it was handed over. */
  audioPlayIndex(index: number): Promise<void>;
  audioSeek(positionMs: number): Promise<void>;
  audioSetRepeat(mode: RepeatMode): Promise<void>;
  audioSetShuffle(enabled: boolean): Promise<void>;
  audioSetRate(rate: number): Promise<void>;
  /** Stops playback, clears the queue and removes the notification. */
  audioStop(): Promise<void>;
  getAudioState(): Promise<AudioPlaybackState>;
  /** file:// JPEG path, or null when no frame could be read. `key` must change when the file changes. */
  getThumbnail(uri: string, key: string, width: number): Promise<string | null>;
  /** Square album art as a file:// JPEG path, or null when the track carries none. Shares the thumbnail cache. */
  getAlbumArt(uri: string, key: string, width: number): Promise<string | null>;
  /** Deletes least recently used thumbnails above `maxBytes` (0 clears all). Resolves bytes remaining. */
  trimThumbnailCache(maxBytes: number): Promise<number>;
  /** System folder picker with persisted read access. Resolves null when cancelled. */
  pickFolder(): Promise<PickedFolder | null>;
  /** Recursively lists videos in a picked folder. Rejects with ERR_PERMISSION when access was revoked. */
  scanFolder(treeUri: string): Promise<FolderVideo[]>;
  releaseFolder(treeUri: string): Promise<void>;
  /** Resolves null when the user cancels. */
  pickVideo(): Promise<PickedVideo | null>;
  /** Starts libVLC in the background so the first video opens quickly. Resolves immediately. */
  warmUp(): Promise<void>;
  /** Band layout of the phone's global equalizer. */
  getEqualizerInfo(): Promise<EqualizerInfo>;
  /** Sound settings saved on the native side (JSON), or null before the first save. */
  getSoundSettings(): Promise<string | null>;
  /**
   * Saves the sound request (JSON: settings, boostLimit, presets with levelsMb, customLevelsMb), applies the boost and
   * equalizer to every app's audio, and shows or hides the controls notification. Reports what the phone accepted.
   */
  updateSoundEffects(requestJson: string): Promise<SoundEffectsStatus>;
  /** Resolves null when the user cancels. The read grant is persisted so the file reloads next time. */
  pickSubtitle(): Promise<PickedSubtitle | null>;
  /** Size in percent and RGB color; applies to videos opened afterwards. */
  configureSubtitles(scale: number, color: number, background: boolean): Promise<void>;
  isPictureInPictureSupported(): boolean;
  /** False when the system refused, usually because picture-in-picture is turned off for the app. */
  enterPictureInPicture(width: number, height: number): Promise<boolean>;
  /** Android 12+: shrink into picture-in-picture when the user leaves the app. */
  setAutoPictureInPicture(enabled: boolean, width: number, height: number): Promise<void>;
  /** Updates the play/pause button and skip labels shown in the picture-in-picture window. */
  setPictureInPicturePlayback(paused: boolean, skipSeconds: number): Promise<void>;
  openPictureInPictureSettings(): Promise<void>;
  getDeviceProfile(): Promise<DeviceProfile>;
  getMediaInfo(uri: string): Promise<MediaInfo>;
  /** Window brightness 0..1, or the system brightness when the window does not override it. */
  getBrightness(): Promise<number>;
  /** 0..1 for this window only; a negative value restores the system brightness. */
  setBrightness(value: number): Promise<void>;
  /** Media stream volume as a step index. */
  getMediaVolume(): Promise<MediaVolume>;
  setMediaVolume(index: number): Promise<void>;
  /**
   * Starts the laptop receiver server and the casting notification. Resolves the state with address and code.
   * Rejects with ERR_NO_NETWORK without Wi-Fi or hotspot, ERR_CAST_SERVER when no port could be opened.
   */
  startCast(): Promise<CastState>;
  /** Tells connected laptops casting stopped, closes the server and removes the notification. */
  stopCast(): Promise<void>;
  getCastState(): Promise<CastState>;
  /** Every laptop must enter the code again; connected laptops are disconnected. */
  forgetCastReceivers(): Promise<void>;
  /**
   * Lets a laptop watch, and optionally control playback for everyone. Refusing one stops it receiving anything.
   * Remembered for that laptop until it is forgotten.
   */
  setCastReceiverAccess(receiverId: string, allowed: boolean, canControl: boolean): Promise<void>;
  /**
   * Plays a video in a connected laptop's browser from `startMs`, replacing what was casting. Rejects with
   * ERR_NO_RECEIVER, ERR_OPEN, or ERR_UNSUPPORTED when the browser can't play the file as it is; messages are for users.
   */
  /** `durationMs` is what the app already knows, used when the phone cannot measure the file (0 when unknown). */
  castMedia(receiverId: string, uri: string, title: string, startMs: number, durationMs: number): Promise<void>;
  /** `positionMs` is used by seek only. */
  castControl(action: CastControlAction, positionMs: number): Promise<void>;
  getCastPlayback(): Promise<CastPlayback | null>;
  /**
   * Mirrors the phone screen to a laptop, after Android's screen-capture prompt. With `withAudio`, what the phone
   * plays is sent too, which needs the microphone permission. Rejects with ERR_DENIED when the prompt is refused.
   */
  startScreenCast(receiverId: string, withAudio: boolean): Promise<void>;

  /** Optional: an app build from before media delete and rename does not have these. Use the wrappers below. */
  getMediaCapabilities?(): Promise<MediaCapabilities>;
  deleteMedia?(uris: string[], kind: MediaKind | 'images'): Promise<DeleteMediaResult>;
  renameMedia?(uri: string, baseName: string, extension: string, kind: MediaKind): Promise<RenameMediaResult>;
  checkMediaExists?(uris: string[]): Promise<string[]>;
  audioQueueRemoveUris?(urisJson: string): Promise<void>;
}

const VlcPlayer = requireNativeModule<VlcPlayerModule>('VlcPlayer');

export default VlcPlayer;

const UNSUPPORTED_CAPABILITIES: MediaCapabilities = { apiLevel: 0, canDeleteMediaStore: false, canRenameMediaStore: false };

/** Error from a media delete or rename call; `code` is one of MediaOpErrorCode (or an unknown native code). */
export class MediaOpError extends Error {
  readonly code: MediaOpErrorCode | string;

  constructor(code: MediaOpErrorCode | string, message: string) {
    super(message);
    this.name = 'MediaOpError';
    this.code = code;
  }
}

function asMediaOpError(error: unknown): MediaOpError {
  if (error instanceof MediaOpError) return error;
  const code = (error as { code?: unknown } | null)?.code;
  const message = error instanceof Error ? error.message : 'Media operation failed';
  return new MediaOpError(typeof code === 'string' ? code : 'ERR_UNKNOWN', message);
}

function unsupported(): MediaOpError {
  return new MediaOpError('ERR_UNSUPPORTED', 'This version of the app cannot change media files');
}

/** Never rejects: an old build without the native functions, or any failure, reads as unsupported. */
export async function getMediaCapabilities(): Promise<MediaCapabilities> {
  if (typeof VlcPlayer.getMediaCapabilities !== 'function') return UNSUPPORTED_CAPABILITIES;
  try {
    return await VlcPlayer.getMediaCapabilities();
  } catch {
    return UNSUPPORTED_CAPABILITIES;
  }
}

/** Permanently deletes MediaStore files after the system confirmation. Rejects with MediaOpError. */
export async function deleteMedia(uris: string[], kind: MediaKind | 'images'): Promise<DeleteMediaResult> {
  if (typeof VlcPlayer.deleteMedia !== 'function') throw unsupported();
  try {
    return await VlcPlayer.deleteMedia(uris, kind);
  } catch (error) {
    throw asMediaOpError(error);
  }
}

/** Renames a MediaStore file (`extension` without the dot). Rejects with MediaOpError. */
export async function renameMedia(
  uri: string,
  baseName: string,
  extension: string,
  kind: MediaKind
): Promise<RenameMediaResult> {
  if (typeof VlcPlayer.renameMedia !== 'function') throw unsupported();
  try {
    return await VlcPlayer.renameMedia(uri, baseName, extension, kind);
  } catch (error) {
    throw asMediaOpError(error);
  }
}

/** The subset of `uris` MediaStore still lists. Rejects with MediaOpError (ERR_UNSUPPORTED on an old build). */
export async function checkMediaExists(uris: string[]): Promise<string[]> {
  if (typeof VlcPlayer.checkMediaExists !== 'function') throw unsupported();
  try {
    return await VlcPlayer.checkMediaExists(uris);
  } catch (error) {
    throw asMediaOpError(error);
  }
}

/** Drops deleted tracks from the music queue; a no-op on an old build. */
export async function audioQueueRemoveUris(uris: string[]): Promise<void> {
  if (uris.length === 0 || typeof VlcPlayer.audioQueueRemoveUris !== 'function') return;
  await VlcPlayer.audioQueueRemoveUris(JSON.stringify(uris));
}
