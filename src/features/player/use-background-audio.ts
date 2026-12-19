import { useEffect, useRef } from 'react';
import { AppState } from 'react-native';

import { useAppSelector } from '@/store';
import VlcPlayer, { type AudioQueueItem } from '@modules/vlc-player';

function warn(scope: string) {
  return (error: unknown) => console.warn(`[player] ${scope}`, error);
}

// How long to wait after the app leaves the screen before handing the sound over; picture-in-picture reports in late.
const HANDOFF_DELAY_MS = 300;

// The video whose sound the music service is holding right now, so the progress saver can read its position.
let handedOffUri: string | null = null;

/** True while the music service, not the video player, is playing this video's sound. */
export function isHandedOff(uri: string): boolean {
  return handedOffUri === uri;
}

type BackgroundAudioOptions = {
  uri: string;
  title: string;
  /** Reads the live position and duration; both in milliseconds. */
  getProgress: () => { position: number; duration: number };
  /** Puts the video back where the sound reached and starts it again. */
  onReturn: (positionMs: number) => void;
  paused: boolean;
  /** The picture-in-picture window is showing, so the video keeps playing itself. Needs a device test. */
  pictureInPictureActive?: boolean;
};

/**
 * Keeps a video's sound going after the app leaves the screen by handing it to the music service, which already
 * owns the notification, the lock-screen controls and audio focus. Coming back does the reverse.
 *
 * The video player stops its own playback when the activity stops, so only one of the two ever holds the file.
 */
export function useBackgroundAudio({
  uri,
  title,
  getProgress,
  onReturn,
  paused,
  pictureInPictureActive = false,
}: BackgroundAudioOptions) {
  const enabled = useAppSelector((state) => state.settings.backgroundAudio);
  // Read inside the listener rather than captured, so a toggle mid-playback takes effect immediately.
  const latest = useRef({ enabled, uri, title, getProgress, onReturn, paused, pictureInPictureActive });
  const handedOff = useRef(false);
  const handoffTimer = useRef<ReturnType<typeof setTimeout>>(undefined);

  useEffect(() => {
    latest.current = { enabled, uri, title, getProgress, onReturn, paused, pictureInPictureActive };
  });

  useEffect(() => {
    const handOff = () => {
      const {
        enabled: on,
        uri: source,
        title: name,
        getProgress: progress,
        paused: isPaused,
        pictureInPictureActive: inPip,
      } = latest.current;
      // Re-checked after the delay: the app may be back, or picture-in-picture may have taken over the video.
      if (AppState.currentState === 'active') return;
      if (!on || isPaused || inPip || handedOff.current) return;
      const { position, duration } = progress();
      const item: AudioQueueItem = {
        uri: source,
        title: name,
        artist: '',
        album: '',
        artKey: '',
        duration,
        // The picture for a video is a frame, not embedded album art.
        artwork: false,
      };
      handedOff.current = true;
      handedOffUri = source;
      VlcPlayer.audioSetQueue(JSON.stringify([item]), 0, position, true).catch((error: unknown) => {
        handedOff.current = false;
        handedOffUri = null;
        warn('could not hand the sound over')(error);
      });
    };

    const subscription = AppState.addEventListener('change', (next) => {
      const { uri: source, onReturn: resume } = latest.current;

      if (next === 'background' || next === 'inactive') {
        clearTimeout(handoffTimer.current);
        handoffTimer.current = setTimeout(handOff, HANDOFF_DELAY_MS);
        return;
      }

      clearTimeout(handoffTimer.current);
      if (next === 'active' && handedOff.current) {
        handedOff.current = false;
        handedOffUri = null;
        VlcPlayer.getAudioState()
          .then((state) => {
            // Only take it back if the service is still on this video; the user may have started music instead.
            if (!state.active || state.uri !== source) return;
            const at = state.positionMs;
            return VlcPlayer.audioStop().then(() => resume(at));
          })
          .catch(warn('could not take the sound back'));
      }
    });

    return () => {
      subscription.remove();
      clearTimeout(handoffTimer.current);
      // Leaving the player screen entirely: the service keeps whatever it was given, so nothing is stopped here.
    };
  }, []);

  return { enabled };
}
