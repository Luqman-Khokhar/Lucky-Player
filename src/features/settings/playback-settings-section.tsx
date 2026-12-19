import { StyleSheet, Switch, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { Chip } from '@/components/ui/chip';
import { Radius, Spacing } from '@/constants/theme';
import { ASPECT_OPTIONS, DECODER_OPTIONS } from '@/features/player/player-options';
import { useTheme } from '@/hooks/use-theme';
import { useAppDispatch, useAppSelector } from '@/store';
import {
  SEEK_STEP_CHOICES,
  setAutoPlayNext,
  setDefaultAspect,
  setFillScreenLandscape,
  setHwDecoding,
  setMatchFrameRate,
  setResumePlayback,
  setSeekStep,
} from '@/store/settings-slice';

export function PlaybackSettingsSection() {
  const theme = useTheme();
  const dispatch = useAppDispatch();
  const { hwDecoding, defaultAspect, fillScreenLandscape, resumePlayback, seekStepSec, autoPlayNext, matchFrameRate } = useAppSelector(
    (state) => state.settings
  );
  const decoder = DECODER_OPTIONS.find((option) => option.value === hwDecoding);
  const aspect = ASPECT_OPTIONS.find((option) => option.value === defaultAspect);

  return (
    <View style={[styles.card, { backgroundColor: theme.backgroundElement }]}>
      <ThemedText type="smallBold" accessibilityRole="header">
        Playback
      </ThemedText>

      <View style={styles.group}>
        <ThemedText type="small">Default decoder</ThemedText>
        <View style={styles.chips} accessibilityRole="radiogroup" accessibilityLabel="Default decoder">
          {DECODER_OPTIONS.map((option) => (
            <Chip
              key={option.value}
              label={option.label}
              accessibilityLabel={`Default decoder: ${option.label}`}
              radio
              selected={option.value === hwDecoding}
              onPress={() => dispatch(setHwDecoding(option.value))}
            />
          ))}
        </View>
        {decoder?.description ? (
          <ThemedText type="small" themeColor="textSecondary">
            {decoder.description}
          </ThemedText>
        ) : null}
      </View>

      <View style={styles.group}>
        <ThemedText type="small">Default aspect ratio</ThemedText>
        <View style={styles.chips}>
          {ASPECT_OPTIONS.map((option) => (
            <Chip
              key={option.value}
              label={option.label}
              accessibilityLabel={`Default aspect ratio: ${option.label}`}
              selected={option.value === defaultAspect}
              onPress={() => dispatch(setDefaultAspect(option.value))}
            />
          ))}
        </View>
        {aspect?.description ? (
          <ThemedText type="small" themeColor="textSecondary">
            {aspect.description}
          </ThemedText>
        ) : null}
      </View>

      <View style={styles.switchRow}>
        <View style={styles.switchText}>
          <ThemedText type="small">Fill screen in landscape</ThemedText>
          <ThemedText type="small" themeColor="textSecondary">
            In landscape, crop the picture to fill the screen. Off uses the default aspect ratio.
          </ThemedText>
        </View>
        <Switch
          value={fillScreenLandscape}
          onValueChange={(value) => {
            dispatch(setFillScreenLandscape(value));
          }}
          accessibilityLabel="Fill screen in landscape"
          trackColor={{ false: theme.backgroundSelected, true: theme.accent }}
        />
      </View>

      <View style={styles.group}>
        <ThemedText type="small">Skip back and forward by</ThemedText>
        <View style={styles.chips} accessibilityRole="radiogroup" accessibilityLabel="Skip back and forward by">
          {SEEK_STEP_CHOICES.map((seconds) => (
            <Chip
              key={seconds}
              label={`${seconds} s`}
              accessibilityLabel={`Skip by ${seconds} seconds`}
              radio
              selected={seconds === seekStepSec}
              onPress={() => dispatch(setSeekStep(seconds))}
            />
          ))}
        </View>
      </View>

      <View style={styles.switchRow}>
        <View style={styles.switchText}>
          <ThemedText type="small">Resume where you left off</ThemedText>
          <ThemedText type="small" themeColor="textSecondary">
            Start each video from its last watched position.
          </ThemedText>
        </View>
        <Switch
          value={resumePlayback}
          onValueChange={(value) => {
            dispatch(setResumePlayback(value));
          }}
          accessibilityLabel="Resume where you left off"
          trackColor={{ false: theme.backgroundSelected, true: theme.accent }}
        />
      </View>

      <View style={styles.switchRow}>
        <View style={styles.switchText}>
          <ThemedText type="small">Play next video automatically</ThemedText>
          <ThemedText type="small" themeColor="textSecondary">
            When a video ends, start the next one from the same list.
          </ThemedText>
        </View>
        <Switch
          value={autoPlayNext}
          onValueChange={(value) => {
            dispatch(setAutoPlayNext(value));
          }}
          accessibilityLabel="Play next video automatically"
          trackColor={{ false: theme.backgroundSelected, true: theme.accent }}
        />
      </View>

      <View style={styles.switchRow}>
        <View style={styles.switchText}>
          <ThemedText type="small">Match screen refresh rate</ThemedText>
          <ThemedText type="small" themeColor="textSecondary">
            Switches the screen to suit the video, such as 120 Hz for 24 fps films, so motion looks smooth.
          </ThemedText>
        </View>
        <Switch
          value={matchFrameRate}
          onValueChange={(value) => {
            dispatch(setMatchFrameRate(value));
          }}
          accessibilityLabel="Match screen refresh rate"
          trackColor={{ false: theme.backgroundSelected, true: theme.accent }}
        />
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    padding: Spacing.three,
    borderRadius: Radius.md,
    gap: Spacing.three,
  },
  group: {
    gap: Spacing.two,
  },
  chips: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: Spacing.two,
  },
  switchRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Spacing.three,
  },
  switchText: {
    flex: 1,
  },
});
