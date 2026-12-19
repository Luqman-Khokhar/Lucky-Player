import { memo } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';

import { ThemedText } from '@/components/themed-text';
import { Icon } from '@/components/ui/icon';
import { IconButton } from '@/components/ui/icon-button';
import { Radius, Spacing } from '@/constants/theme';
import type { LibraryVideo } from '@/db';
import { formatTime } from '@/features/player/format-time';
import { useTheme } from '@/hooks/use-theme';
import { formatBytes, formatDate, resolutionLabel } from '@/utils/format';

import { VideoThumbnail } from './video-thumbnail';

export const ROW_THUMBNAIL_WIDTH = 132;

type VideoRowProps = {
  video: LibraryVideo;
  /** Show the folder name instead of the date, for lists that mix folders. */
  showFolder?: boolean;
  onPress: (video: LibraryVideo) => void;
  onToggleFavorite: (video: LibraryVideo) => void;
  /** Selection mode is on for the list: taps toggle the row instead of playing. */
  selecting?: boolean;
  selected?: boolean;
  /** Passing this turns selection on for the row (rename and delete are available on this phone). */
  onToggleSelect?: (video: LibraryVideo) => void;
  onLongPress?: (video: LibraryVideo) => void;
  /** Opens the row's action menu (rename, delete, favorite). */
  onMore?: (video: LibraryVideo) => void;
};

const READ_ONLY_HINT = 'Folder was added read-only';

export const VideoRow = memo(function VideoRow({
  video,
  showFolder = false,
  onPress,
  onToggleFavorite,
  selecting = false,
  selected = false,
  onToggleSelect,
  onLongPress,
  onMore,
}: VideoRowProps) {
  const theme = useTheme();
  const selectable = onToggleSelect !== undefined && video.source === 'mediastore';
  const blocked = selecting && !selectable;
  const progress = video.duration > 0 ? video.position / video.duration : 0;
  const meta = [
    resolutionLabel(video.width, video.height),
    formatBytes(video.size),
    showFolder ? video.folderName : formatDate(video.modifiedAt),
  ]
    .filter(Boolean)
    .join(' · ');

  return (
    <View style={styles.row}>
      <Pressable
        accessibilityRole={selecting ? 'checkbox' : 'button'}
        accessibilityLabel={video.duration > 0 ? `${video.name}, ${formatTime(video.duration)}` : video.name}
        accessibilityHint={
          blocked ? READ_ONLY_HINT : selecting ? undefined : video.position > 0 ? 'Resumes playback' : 'Plays the video'
        }
        accessibilityState={selecting ? { checked: selected, disabled: blocked } : undefined}
        disabled={blocked}
        onPress={() => (selecting ? onToggleSelect?.(video) : onPress(video))}
        onLongPress={selectable && !selecting ? () => onLongPress?.(video) : undefined}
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
        <VideoThumbnail
          uri={video.uri}
          thumbnailKey={video.thumbnailKey}
          width={ROW_THUMBNAIL_WIDTH}
          duration={video.duration}
          progress={progress}
        />
        <View style={styles.text}>
          <ThemedText numberOfLines={2} style={styles.name}>
            {video.name}
          </ThemedText>
          <ThemedText type="caption" themeColor="textTertiary" numberOfLines={1}>
            {meta}
          </ThemedText>
        </View>
      </Pressable>
      {selecting ? null : (
        <>
          <IconButton
            icon={video.favorite ? 'favorite' : 'heart_plus'}
            label={video.favorite ? `Remove ${video.name} from favorites` : `Add ${video.name} to favorites`}
            color={video.favorite ? theme.danger : theme.textSecondary}
            pressedColor={theme.backgroundSelected}
            onPress={() => onToggleFavorite(video)}
          />
          {onMore ? (
            <IconButton
              icon="more_vert"
              label={`More for ${video.name}`}
              color={theme.textSecondary}
              pressedColor={theme.backgroundSelected}
              onPress={() => onMore(video)}
            />
          ) : null}
        </>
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
  text: {
    flex: 1,
    gap: Spacing.half,
  },
  name: {
    fontSize: 15,
    lineHeight: 20,
    fontWeight: 700,
    letterSpacing: -0.2,
  },
});
