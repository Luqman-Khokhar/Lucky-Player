import { memo } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { Icon } from '@/components/ui/icon';
import { IconButton } from '@/components/ui/icon-button';
import { Radius, Spacing } from '@/constants/theme';
import type { LibraryTrack } from '@/db';
import { formatTime } from '@/features/player/format-time';
import { useTheme } from '@/hooks/use-theme';

import { AlbumArt, ROW_ART_WIDTH } from './album-art';

type TrackRowProps = {
  track: LibraryTrack;
  /** Show the folder name instead of the album, for lists that mix folders. */
  showFolder?: boolean;
  /** Show the track number instead of the art, inside a single album. */
  showTrackNumber?: boolean;
  onPress: (track: LibraryTrack) => void;
  onToggleFavorite: (track: LibraryTrack) => void;
  /** Opens the row's action menu. Without it the row shows the favorite button instead. */
  onMore?: (track: LibraryTrack) => void;
  /** Selection mode is on for the list: taps toggle the row instead of playing. */
  selecting?: boolean;
  selected?: boolean;
  /** Passing this turns selection on for the row (rename and delete are available on this phone). */
  onToggleSelect?: (track: LibraryTrack) => void;
  onLongPress?: (track: LibraryTrack) => void;
};

const READ_ONLY_HINT = 'Folder was added read-only';

export const TrackRow = memo(function TrackRow({
  track,
  showFolder = false,
  showTrackNumber = false,
  onPress,
  onToggleFavorite,
  onMore,
  selecting = false,
  selected = false,
  onToggleSelect,
  onLongPress,
}: TrackRowProps) {
  const theme = useTheme();
  const selectable = onToggleSelect !== undefined && track.source === 'mediastore';
  const blocked = selecting && !selectable;
  const second = [track.artist || 'Unknown artist', showFolder ? track.folderName : track.album]
    .filter(Boolean)
    .join(' · ');

  return (
    <View style={styles.row}>
      <Pressable
        accessibilityRole={selecting ? 'checkbox' : 'button'}
        accessibilityLabel={`${track.title}, ${track.artist || 'unknown artist'}, ${formatTime(track.duration)}`}
        accessibilityHint={
          blocked ? READ_ONLY_HINT : selecting ? undefined : track.position > 0 ? 'Resumes playback' : 'Plays the track'
        }
        accessibilityState={selecting ? { checked: selected, disabled: blocked } : undefined}
        disabled={blocked}
        onPress={() => (selecting ? onToggleSelect?.(track) : onPress(track))}
        onLongPress={selectable && !selecting ? () => onLongPress?.(track) : undefined}
        style={({ pressed }) => [
          styles.main,
          (pressed || selected) && { backgroundColor: theme.accentSoft },
          blocked && styles.blocked,
        ]}>
        {selecting ? (
          <Icon
            name={selected ? 'check_circle' : 'radio_button_unchecked'}
            size={24}
            color={selected ? theme.accentText : theme.textSecondary}
          />
        ) : null}
        {showTrackNumber ? (
          <View style={styles.number}>
            <ThemedText type="small" themeColor="textSecondary" style={styles.numberText}>
              {track.trackNo > 0 ? String(track.trackNo) : '–'}
            </ThemedText>
          </View>
        ) : (
          <AlbumArt uri={track.uri} artKey={track.artKey} width={ROW_ART_WIDTH} />
        )}
        <View style={styles.text}>
          <ThemedText numberOfLines={1} style={styles.title}>
            {track.title}
          </ThemedText>
          <ThemedText type="caption" themeColor="textTertiary" numberOfLines={1}>
            {second}
          </ThemedText>
        </View>
        <ThemedText type="caption" themeColor="textTertiary" style={styles.duration}>
          {formatTime(track.duration)}
        </ThemedText>
      </Pressable>
      {selecting ? null : track.favorite ? (
        <Icon name="favorite" size={16} color={theme.danger} />
      ) : null}
      {selecting ? null : onMore ? (
        <IconButton
          icon="more_vert"
          label={`More for ${track.title}`}
          color={theme.textSecondary}
          pressedColor={theme.backgroundSelected}
          onPress={() => onMore(track)}
        />
      ) : (
        <IconButton
          icon={track.favorite ? 'favorite' : 'heart_plus'}
          label={track.favorite ? `Remove ${track.title} from favorites` : `Add ${track.title} to favorites`}
          color={track.favorite ? theme.danger : theme.textSecondary}
          pressedColor={theme.backgroundSelected}
          onPress={() => onToggleFavorite(track)}
        />
      )}
    </View>
  );
});

const styles = StyleSheet.create({
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingRight: Spacing.two,
  },
  main: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: Spacing.three,
    paddingVertical: Spacing.two,
    paddingHorizontal: Spacing.three,
    borderRadius: Radius.md,
  },
  blocked: {
    opacity: 0.5,
  },
  number: {
    width: ROW_ART_WIDTH / 2,
    alignItems: 'center',
  },
  numberText: {
    fontVariant: ['tabular-nums'],
  },
  text: {
    flex: 1,
    gap: Spacing.half,
  },
  title: {
    fontSize: 15,
    lineHeight: 20,
    fontWeight: 700,
    letterSpacing: -0.2,
  },
  duration: {
    fontVariant: ['tabular-nums'],
  },
});
