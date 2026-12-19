import type { StyleProp, ViewStyle } from 'react-native';

export type AspectMode = 'fit' | 'fill' | 'fitScreen' | '16:9' | '4:3' | 'original';
export type HwDecodingMode = 'auto' | 'hw' | 'sw';
export type PlaybackState = 'opening' | 'playing' | 'paused' | 'stopped' | 'ended';

export type TrackDescription = { id: number; name: string };

export type PlayerTracks = {
  audio: TrackDescription[];
  subtitle: TrackDescription[];
  selectedAudio: number;
  selectedSubtitle: number;
};

export type LoadEventPayload = {
  duration: number;
  seekable: boolean;
  width: number;
  height: number;
  videoCodec: string;
  /** Frames per second, 0 when unknown */
  frameRate: number;
  hardwareDecoding: boolean;
  tracks: PlayerTracks;
};

export type PictureInPictureEventPayload = { active: boolean };
/**
 * The native player already applied the action; `paused` is its state afterwards. Sources: picture-in-picture and
 * headset buttons (toggle, play, pause, rewind, forward), automatic pauses and resumes (pause, play), and a refused
 * play while another app holds audio focus (blocked).
 */
export type PlaybackControlEventPayload = {
  action: 'toggle' | 'play' | 'pause' | 'rewind' | 'forward' | 'blocked';
  paused: boolean;
};

export type ProgressEventPayload = { position: number; duration: number };
export type BufferingEventPayload = { percent: number };
export type PlaybackStateEventPayload = { state: PlaybackState };
export type ErrorEventPayload = { code: 'open_failed' | 'permission_denied' | 'playback_error'; message: string };
export type DecoderFallbackEventPayload = {
  reason: 'playback_error' | 'no_video_output';
  codec: string;
  position: number;
};

type NativeEventHandler<T> = (event: { nativeEvent: T }) => void;

export type VlcPlayerViewRef = {
  seek(positionMs: number): Promise<void>;
  addSubtitle(uri: string): Promise<boolean>;
};

export type VlcPlayerViewProps = {
  source: string | null;
  /** Milliseconds. Read only when the source loads. */
  startPosition?: number;
  /** Subtitle file added on every load: content:// with a persisted grant, or file:// */
  externalSubtitle?: string;
  /** Switch the display to a refresh rate that is a whole multiple of the frame rate. Default true */
  matchFrameRate?: boolean;
  /** Skip step for picture-in-picture and headset buttons. Default 10 */
  skipSeconds?: number;
  paused?: boolean;
  /** 0.25 – 4 */
  rate?: number;
  /** 0 – 200 */
  volume?: number;
  aspect?: AspectMode;
  /** 1 – 4, scales the video around its center */
  zoom?: number;
  hwDecoding?: HwDecodingMode;
  audioTrack?: number;
  /** -1 disables subtitles */
  subtitleTrack?: number;
  /** Milliseconds, positive delays audio */
  audioDelay?: number;
  /** Milliseconds, positive delays subtitles */
  subtitleDelay?: number;
  onLoad?: NativeEventHandler<LoadEventPayload>;
  onProgress?: NativeEventHandler<ProgressEventPayload>;
  onBuffering?: NativeEventHandler<BufferingEventPayload>;
  onPlaybackStateChange?: NativeEventHandler<PlaybackStateEventPayload>;
  onEnd?: NativeEventHandler<Record<string, never>>;
  onError?: NativeEventHandler<ErrorEventPayload>;
  onDecoderFallback?: NativeEventHandler<DecoderFallbackEventPayload>;
  onTracksChanged?: NativeEventHandler<PlayerTracks>;
  onPictureInPictureChange?: NativeEventHandler<PictureInPictureEventPayload>;
  /** The native player changed playback on its own; mirror `paused` from it. */
  onPlaybackControl?: NativeEventHandler<PlaybackControlEventPayload>;
  style?: StyleProp<ViewStyle>;
};

export type HardwareDecoder = {
  codec: string;
  name: string;
  hardware: boolean;
  maxWidth: number;
  maxHeight: number;
  tenBit: boolean;
};

export type DeviceProfile = {
  manufacturer: string;
  brand: string;
  model: string;
  device: string;
  hardware: string;
  board: string;
  socManufacturer: string;
  socModel: string;
  androidVersion: string;
  sdkInt: number;
  isTranssion: boolean;
  isMediaTek: boolean;
  totalRamMb: number;
  lowRamDevice: boolean;
  refreshRates: number[];
  currentRefreshRate: number;
  supportedAbis: string[];
  libVlcVersion: string;
  hardwareDecoders: HardwareDecoder[];
};

export type ScannedVideo = {
  mediaId: number;
  /** content://media/external/video/media/<id> */
  uri: string;
  name: string;
  size: number;
  /** Milliseconds */
  duration: number;
  width: number;
  height: number;
  /** Epoch milliseconds */
  modifiedAt: number;
  addedAt: number;
  mimeType: string;
  bucketId: string;
  bucketName: string;
  relativePath: string;
};

export type ScannedAudio = {
  mediaId: number;
  /** content://media/external/audio/media/<id> */
  uri: string;
  /** File name on disk. */
  name: string;
  /** Tagged title, falling back to the file name. */
  title: string;
  size: number;
  /** Milliseconds */
  duration: number;
  /** Epoch milliseconds */
  modifiedAt: number;
  addedAt: number;
  mimeType: string;
  /** Empty when the file carries no tag. */
  artist: string;
  album: string;
  albumId: number;
  /** Track number within its disc, 0 when untagged. */
  trackNo: number;
  /** 0 when untagged. */
  year: number;
  bucketId: string;
  bucketName: string;
  relativePath: string;
};

export type RepeatMode = 'off' | 'all' | 'one';

/** One entry of the music queue handed to the playback service. */
export type AudioQueueItem = {
  uri: string;
  title: string;
  artist: string;
  album: string;
  /** Cache key for the album art, from `artKeyFor`. Empty falls back to a key derived from the uri. */
  artKey: string;
  /** Milliseconds; 0 when unknown. */
  duration: number;
  /** False for a video played as audio, whose picture is a frame rather than embedded art. */
  artwork?: boolean;
};

/** A queue entry as the queue screen sees it, in play order. */
export type AudioQueueEntry = AudioQueueItem & { index: number };

export type AudioPlaybackState = {
  /** False when nothing is loaded and the notification is gone. */
  active: boolean;
  playing: boolean;
  loading: boolean;
  uri: string | null;
  title: string | null;
  artist: string | null;
  album: string | null;
  artKey: string | null;
  positionMs: number;
  durationMs: number;
  /** Position in the play order, which is what the queue screen lists. */
  index: number | null;
  queueSize: number;
  /** Bumped whenever the queue changes; re-read the queue when it moves. */
  queueVersion: number;
  repeat: RepeatMode;
  shuffle: boolean;
  rate: number;
  /** Set only on the state that reports a failure. */
  errorCode?: string;
  errorMessage?: string;
  /** Counts failures, so two failures with the same message are still told apart. */
  errorId?: number;
};

export type PickedFolder = {
  /** Persisted SAF tree URI */
  uri: string;
  name: string;
};

export type FolderVideo = {
  /** SAF document URI inside the tree */
  uri: string;
  name: string;
  size: number;
  /** Epoch milliseconds, 0 when the provider does not report it */
  modifiedAt: number;
  mimeType: string;
  /** Document id of the containing folder */
  parentId: string;
  folderName: string;
  /** Display path from the picked folder, e.g. "Downloads/Anime" */
  folderPath: string;
};

export type PickedVideo = {
  uri: string;
  name: string;
  /** Bytes, -1 when the provider does not report it */
  size: number;
  mimeType: string;
  /** false when Android refused a persistable grant; resume after restart then relies on READ_MEDIA_VIDEO */
  persisted: boolean;
};

export type MediaVolume = { current: number; max: number };

export type PickedSubtitle = { uri: string; name: string };

/** What the phone did with a request for one sound effect on the global audio output. */
export type SoundEffectResult = {
  ok: boolean;
  enabled: boolean;
  /** False when another app currently controls the global effects. */
  hasControl?: boolean;
  error?: string;
};

export type SoundEffectsStatus = { boost: SoundEffectResult; equalizer: SoundEffectResult };

export type EqualizerInfo =
  | { ok: true; centerHz: number[]; minMb: number; maxMb: number }
  | { ok: false; error: string };

export type VideoTrackInfo ={ id: number; codec: string; width: number; height: number; fps: number; bitrate: number };
export type AudioTrackInfo = {
  id: number;
  codec: string;
  language: string;
  description: string;
  channels: number;
  sampleRate: number;
};
export type SubtitleTrackInfo = { id: number; codec: string; language: string; description: string };

/** How a laptop reaches the phone: the same Wi-Fi, the phone's hotspot, or another local network. */
export type CastNetworkKind = 'wifi' | 'hotspot' | 'lan';

/** A laptop browser that opened the receiver page and paired. */
export type CastReceiver = {
  id: string;
  /** e.g. "Chrome · Linux" */
  name: string;
  browser: string;
  os: string;
  /** Epoch milliseconds */
  connectedAt: number;
  /** Entering the code is not permission to watch; the phone allows each laptop. */
  allowed: boolean;
  /** Allowed laptops may also play, pause and seek what everyone is watching. */
  canControl: boolean;
  /** Receiving the video being cast right now. */
  watching: boolean;
};

export type CastState = {
  running: boolean;
  /** http://<phone IP>:<port>; null while stopped or while the phone has no Wi-Fi or hotspot address */
  address: string | null;
  network: CastNetworkKind | null;
  /** 4-digit code a new laptop enters once; null while stopped. Renewed after many wrong guesses. */
  code: string | null;
  receivers: CastReceiver[];
};

/** What the laptop's video is doing; `disconnected` while that laptop has no connection to the phone. */
export type CastPlaybackStatus = 'loading' | 'blocked' | 'buffering' | 'playing' | 'paused' | 'ended' | 'error' | 'disconnected';

/** What a laptop is showing: a video file, or the mirrored phone screen. */
export type CastPlaybackKind = 'video' | 'screen';

/** What a laptop is showing, as last reported by its page (about once a second). */
export type CastPlayback = {
  receiverId: string;
  receiverName: string;
  kind: CastPlaybackKind;
  /** Empty while mirroring the screen */
  uri: string;
  title: string;
  status: CastPlaybackStatus;
  /** Mirroring only: the captured sound is being replaced with silence. */
  muted: boolean;
  positionMs: number;
  durationMs: number;
  /** Set when status is `error` */
  error: string | null;
};

/** `mute` and `unmute` apply to mirroring only. */
export type CastControlAction = 'play' | 'pause' | 'seek' | 'stop' | 'mute' | 'unmute';

export type MediaKind = 'video' | 'audio';

export type MediaCapabilities = {
  apiLevel: number;
  canDeleteMediaStore: boolean;
  canRenameMediaStore: boolean;
};

/** Codes the media delete and rename functions reject with (the rest of a result carries them per file). */
export type MediaOpErrorCode =
  | 'ERR_INVALID_URI'
  | 'ERR_TOO_MANY'
  | 'ERR_IN_PROGRESS'
  | 'ERR_NOT_DELETED'
  | 'ERR_NAME_INVALID'
  | 'ERR_EXT_NOT_ALLOWED'
  | 'ERR_NAME_EXISTS'
  | 'ERR_PERMISSION_DENIED'
  | 'ERR_NOT_FOUND'
  | 'ERR_READ_ONLY'
  | 'ERR_UNSUPPORTED';

export type DeleteMediaResult = {
  deleted: string[];
  failed: { uri: string; code: string }[];
  /** The user declined the system prompt; chunks not yet asked about were skipped. */
  cancelled: boolean;
};

export type RenameMediaResult = {
  uri: string;
  /** Display name now stored by MediaStore, with extension. */
  name: string;
  mimeType: string;
  /** Epoch milliseconds, same unit as ScannedVideo.modifiedAt */
  modifiedAt: number;
  size: number;
  /** The name MediaStore actually kept when it differs from the requested one, else null. */
  renamedTo: string | null;
};

export type MediaInfo = {
  duration: number;
  video: VideoTrackInfo[];
  audio: AudioTrackInfo[];
  subtitle: SubtitleTrackInfo[];
};
