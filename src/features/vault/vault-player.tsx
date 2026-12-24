import { useRef, useState } from 'react';
import { ActivityIndicator, StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { Button } from '@/components/ui/button';
import { Icon } from '@/components/ui/icon';
import { IconButton } from '@/components/ui/icon-button';
import { Spacing } from '@/constants/theme';
import { formatTime } from '@/features/player/format-time';
import { SeekBar } from '@/features/player/seek-bar';
import { useTheme } from '@/hooks/use-theme';
import Vault, { VaultMediaView, type VaultFile, type VaultMediaState, type VaultMediaViewRef } from '@modules/vault';

import { mediaKind } from './vault-media-kind';

const SKIP_MS = 10_000;

/** Playback of a vault video or track. Nothing about it is remembered once it closes. */
export function VaultPlayer({ file, onClose }: { file: VaultFile; onClose: () => void }) {
  const theme = useTheme();
  const player = useRef<VaultMediaViewRef>(null);
  const [state, setState] = useState<VaultMediaState>('opening');
  const [progress, setProgress] = useState({ position: 0, duration: 0 });
  const playing = state === 'playing';

  const seek = (ms: number) => {
    Vault.touch();
    setProgress((current) => ({ ...current, position: ms }));
    void player.current?.seekTo(ms);
  };

  return (
    <View style={styles.root}>
      <View style={styles.stage}>
        <VaultMediaView
          ref={player}
          fileId={file.id}
          style={styles.video}
          onState={(event) => {
            const next = event.nativeEvent.state;
            setState(next);
            // The file has been let go of, so there is nothing left to show.
            if (next === 'stopped') onClose();
          }}
          onProgress={(event) => setProgress(event.nativeEvent)}
        />
        <View style={styles.cover} pointerEvents="box-none">
          {mediaKind(file.mimeType) === 'audio' && state !== 'error' ? (
            <Icon name="music_note" size={96} color={theme.playerTextSecondary} />
          ) : null}
          {state === 'opening' ? <ActivityIndicator color={theme.playerAccent} accessibilityLabel="Opening" /> : null}
          {state === 'error' ? (
            <>
              <ThemedText type="small" accessibilityLiveRegion="polite" style={{ color: theme.playerText }}>
                This file could not be played. Export it to open it in another app.
              </ThemedText>
              <Button label="Back to vault" variant="secondary" onPress={onClose} />
            </>
          ) : null}
        </View>
      </View>
      <View style={styles.controls}>
        <View style={styles.seek}>
          <ThemedText type="caption" style={[styles.time, { color: theme.playerTextSecondary }]}>
            {formatTime(progress.position)}
          </ThemedText>
          <SeekBar position={progress.position} duration={progress.duration} skipMs={SKIP_MS} onSeek={seek} onScrub={() => Vault.touch()} />
          <ThemedText type="caption" style={[styles.time, { color: theme.playerTextSecondary }]}>
            {formatTime(progress.duration)}
          </ThemedText>
        </View>
        <IconButton
          icon={playing ? 'pause' : 'play_arrow'}
          label={playing ? 'Pause' : 'Play'}
          size="lg"
          color={theme.playerText}
          pressedColor={theme.playerPressed}
          disabled={state === 'error' || state === 'opening'}
          onPress={() => void (playing ? player.current?.pause() : player.current?.play())}
          style={styles.button}
        />
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  root: {
    flex: 1,
  },
  stage: {
    flex: 1,
  },
  video: {
    flex: 1,
  },
  cover: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    bottom: 0,
    alignItems: 'center',
    justifyContent: 'center',
    gap: Spacing.three,
    padding: Spacing.four,
  },
  controls: {
    paddingHorizontal: Spacing.three,
    paddingBottom: Spacing.two,
  },
  seek: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Spacing.two,
  },
  time: {
    fontVariant: ['tabular-nums'],
  },
  button: {
    alignSelf: 'center',
  },
});
