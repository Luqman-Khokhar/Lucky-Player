import { useCallback, useEffect, useMemo, useState } from 'react';
import { StyleSheet, View, type AccessibilityActionEvent } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, { Easing, useAnimatedStyle, useSharedValue, withTiming } from 'react-native-reanimated';
import { scheduleOnRN } from 'react-native-worklets';

import { ThemedText } from '@/components/themed-text';
import { Elevation, Radius, Spacing } from '@/constants/theme';
import { useTheme } from '@/hooks/use-theme';

import { formatTime } from './format-time';
import { createProgressStore, useProgressValue, type ProgressStore } from './progress-store';

const HIT_HEIGHT = 44;
const TRACK_HEIGHT = 6;
const THUMB_SIZE = 16;
const BUBBLE_WIDTH = 76;
const PROGRESS_TWEEN_MS = 250;
const SCRUB_UI_MS = 66;
const KEEP_ALIVE_MS = 1000;

type SeekBarProps = {
  /** Shared progress feed; leave out and pass `position` and `duration` instead for plain values. */
  store?: ProgressStore;
  position?: number;
  duration?: number;
  skipMs: number;
  onSeek: (positionMs: number) => void;
  /** Called when a drag starts, then about once a second while it lasts, e.g. to keep controls visible. */
  onScrub?: () => void;
};

function toRatio(x: number, width: number) {
  'worklet';
  return Math.min(1, Math.max(0, x / Math.max(1, width)));
}

function nowMs() {
  'worklet';
  return Date.now();
}

export function SeekBar({ store: storeProp, position, duration, skipMs, onSeek, onScrub }: SeekBarProps) {
  const theme = useTheme();
  // Callers without a shared store (the cast remote) pass plain values, which feed a private store.
  const [ownStore] = useState(createProgressStore);
  const store = storeProp ?? ownStore;
  useEffect(() => {
    if (!storeProp) ownStore.set({ position: position ?? 0, duration: duration ?? 0 });
  }, [storeProp, ownStore, position, duration]);
  const trackWidth = useSharedValue(0);
  const progress = useSharedValue(0);
  const scrubRatio = useSharedValue(0);
  const scrubbing = useSharedValue(false);
  const lastBubbleAt = useSharedValue(0);
  const lastKeepAliveAt = useSharedValue(0);
  const [scrubMs, setScrubMs] = useState<number | null>(null);
  // Spoken value; changes once a second, which is also how often this component re-renders during playback.
  const spokenValue = useProgressValue(store, (p) => `${formatTime(p.position)} of ${formatTime(p.duration)}`);

  const syncFill = useCallback(() => {
    const { position, duration } = store.get();
    const ratio = duration > 0 ? Math.min(1, Math.max(0, position / duration)) : 0;
    progress.set(withTiming(ratio, { duration: PROGRESS_TWEEN_MS, easing: Easing.linear }));
  }, [store, progress]);

  // The bar follows the store directly on the UI thread; it is left alone while a finger is dragging it.
  useEffect(() => {
    syncFill();
    return store.subscribe(() => {
      if (!scrubbing.get()) syncFill();
    });
  }, [store, scrubbing, syncFill]);

  const gesture = useMemo(() => {
    const beginScrub = (value: number) => {
      setScrubMs(value * store.get().duration);
      onScrub?.();
    };
    const showScrub = (value: number) => setScrubMs(value * store.get().duration);
    const keepAlive = () => onScrub?.();
    const commit = (value: number) => {
      setScrubMs(null);
      const { duration } = store.get();
      if (duration > 0) onSeek(value * duration);
    };
    const cancel = () => {
      setScrubMs(null);
      syncFill();
    };
    return Gesture.Pan()
      .minDistance(0)
      .hitSlop({ vertical: Spacing.two })
      .onBegin((event) => {
        scrubbing.set(true);
        scrubRatio.set(toRatio(event.x, trackWidth.get()));
        const now = nowMs();
        lastBubbleAt.set(now);
        lastKeepAliveAt.set(now);
        scheduleOnRN(beginScrub, scrubRatio.get());
      })
      .onUpdate((event) => {
        scrubRatio.set(toRatio(event.x, trackWidth.get()));
        const now = nowMs();
        if (now - lastBubbleAt.get() >= SCRUB_UI_MS) {
          lastBubbleAt.set(now);
          scheduleOnRN(showScrub, scrubRatio.get());
        }
        if (now - lastKeepAliveAt.get() >= KEEP_ALIVE_MS) {
          lastKeepAliveAt.set(now);
          scheduleOnRN(keepAlive);
        }
      })
      .onFinalize((_event, success) => {
        if (!scrubbing.get()) return;
        scrubbing.set(false);
        if (success) {
          progress.set(scrubRatio.get());
          scheduleOnRN(commit, scrubRatio.get());
        } else {
          scheduleOnRN(cancel);
        }
      });
  }, [store, onSeek, onScrub, syncFill, progress, scrubRatio, scrubbing, trackWidth, lastBubbleAt, lastKeepAliveAt]);

  const fillStyle = useAnimatedStyle(() => ({
    width: (scrubbing.get() ? scrubRatio.get() : progress.get()) * trackWidth.get(),
  }));

  const thumbStyle = useAnimatedStyle(() => {
    const current = scrubbing.get() ? scrubRatio.get() : progress.get();
    return {
      transform: [
        { translateX: current * trackWidth.get() - THUMB_SIZE / 2 },
        { scale: withTiming(scrubbing.get() ? 1.6 : 1, { duration: 120 }) },
      ],
    };
  });

  const bubbleStyle = useAnimatedStyle(() => {
    const x = scrubRatio.get() * trackWidth.get() - BUBBLE_WIDTH / 2;
    return { transform: [{ translateX: Math.min(Math.max(0, x), Math.max(0, trackWidth.get() - BUBBLE_WIDTH)) }] };
  });

  const onAccessibilityAction = (event: AccessibilityActionEvent) => {
    const { position } = store.get();
    if (event.nativeEvent.actionName === 'increment') onSeek(position + skipMs);
    if (event.nativeEvent.actionName === 'decrement') onSeek(position - skipMs);
  };

  return (
    <GestureDetector gesture={gesture}>
      <View
        style={styles.hitArea}
        onLayout={(event) => trackWidth.set(event.nativeEvent.layout.width)}
        accessible
        accessibilityRole="adjustable"
        accessibilityLabel="Playback position"
        accessibilityValue={{ text: spokenValue }}
        accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
        onAccessibilityAction={onAccessibilityAction}>
        <View style={[styles.track, { backgroundColor: theme.playerTrack }]}>
          <Animated.View style={[styles.fill, { backgroundColor: theme.playerAccent }, fillStyle]} />
        </View>
        <Animated.View pointerEvents="none" style={[styles.thumb, Elevation.low, { backgroundColor: theme.playerAccent, shadowColor: theme.playerBackground }, thumbStyle]}
        />
        {scrubMs !== null ? (
          <Animated.View pointerEvents="none" style={[styles.bubble, { backgroundColor: theme.playerSheet }, bubbleStyle]}>
            <ThemedText type="smallBold" style={[styles.bubbleText, { color: theme.playerText }]}>
              {formatTime(scrubMs)}
            </ThemedText>
          </Animated.View>
        ) : null}
      </View>
    </GestureDetector>
  );
}

const styles = StyleSheet.create({
  hitArea: {
    flex: 1,
    height: HIT_HEIGHT,
    justifyContent: 'center',
  },
  track: {
    height: TRACK_HEIGHT,
    borderRadius: Radius.pill,
    overflow: 'hidden',
  },
  fill: {
    height: '100%',
  },
  thumb: {
    position: 'absolute',
    left: 0,
    top: (HIT_HEIGHT - THUMB_SIZE) / 2,
    width: THUMB_SIZE,
    height: THUMB_SIZE,
    borderRadius: THUMB_SIZE / 2,
  },
  bubble: {
    position: 'absolute',
    left: 0,
    bottom: HIT_HEIGHT,
    width: BUBBLE_WIDTH,
    paddingVertical: Spacing.one,
    borderRadius: Radius.sm,
    alignItems: 'center',
  },
  bubbleText: {
    fontVariant: ['tabular-nums'],
  },
});
