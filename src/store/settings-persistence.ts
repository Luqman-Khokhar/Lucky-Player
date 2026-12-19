import { THEME_CHOICES } from '@/constants/theme';
import { getSetting, setSetting } from '@/db';
import { AppState } from 'react-native';

import { store } from './index';
import {
  ASPECT_CHOICES,
  SEEK_STEP_CHOICES,
  SUBTITLE_COLOR_CHOICES,
  SUBTITLE_SIZE_CHOICES,
  THEME_MODE_CHOICES,
  settingsHydrated,
  type SettingsState,
} from './settings-slice';

const SETTINGS_KEY = 'app.settings';
const SAVE_DEBOUNCE_MS = 300;

/** Changes made before hydration finished would be overwritten by it, and must not be saved over the stored value. */
let hydrated = false;

function parseSettings(value: unknown): Partial<SettingsState> {
  if (typeof value !== 'object' || value === null) return {};
  const input = value as Record<string, unknown>;
  const result: Partial<SettingsState> = {};
  if (input.hwDecoding === 'auto' || input.hwDecoding === 'hw' || input.hwDecoding === 'sw') {
    result.hwDecoding = input.hwDecoding;
  }
  const aspect = ASPECT_CHOICES.find((choice) => choice === input.defaultAspect);
  if (aspect) result.defaultAspect = aspect;
  if (typeof input.fillScreenLandscape === 'boolean') result.fillScreenLandscape = input.fillScreenLandscape;
  if (typeof input.resumePlayback === 'boolean') result.resumePlayback = input.resumePlayback;
  if (typeof input.autoPlayNext === 'boolean') result.autoPlayNext = input.autoPlayNext;
  if (typeof input.backgroundAudio === 'boolean') result.backgroundAudio = input.backgroundAudio;
  if (typeof input.matchFrameRate === 'boolean') result.matchFrameRate = input.matchFrameRate;
  if (typeof input.subtitleBackground === 'boolean') result.subtitleBackground = input.subtitleBackground;
  const size = SUBTITLE_SIZE_CHOICES.find((choice) => choice === input.subtitleSize);
  if (size) result.subtitleSize = size;
  const color = SUBTITLE_COLOR_CHOICES.find((choice) => choice === input.subtitleColor);
  if (color) result.subtitleColor = color;
  if (SEEK_STEP_CHOICES.some((choice) => choice === input.seekStepSec)) result.seekStepSec = input.seekStepSec as number;
  const theme = THEME_CHOICES.find((choice) => choice === input.theme);
  if (theme) result.theme = theme;
  // The accent is checked against the theme that ends up in use, not here, so a theme swap keeps it.
  if (typeof input.accent === 'string') result.accent = input.accent;
  const themeMode = THEME_MODE_CHOICES.find((choice) => choice === input.themeMode);
  if (themeMode) result.themeMode = themeMode;
  return result;
}

export async function hydrateSettings(): Promise<void> {
  try {
    const raw = await getSetting(SETTINGS_KEY);
    if (!raw) return;
    try {
      store.dispatch(settingsHydrated(parseSettings(JSON.parse(raw))));
    } catch {
      // Corrupt value: keep defaults; the next change overwrites it.
    }
  } finally {
    hydrated = true;
  }
}

/** Saves settings whenever they change. Returns an unsubscribe function. */
export function persistSettingsChanges(): () => void {
  let previous = store.getState().settings;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let pending: SettingsState | null = null;
  const save = () => {
    clearTimeout(timer);
    timer = undefined;
    if (!pending) return;
    const value = pending;
    pending = null;
    setSetting(SETTINGS_KEY, JSON.stringify(value)).catch((error: unknown) =>
      console.warn('[settings] save failed', error)
    );
  };
  const unsubscribe = store.subscribe(() => {
    const next = store.getState().settings;
    if (next === previous) return;
    previous = next;
    if (!hydrated) return;
    pending = next;
    clearTimeout(timer);
    timer = setTimeout(save, SAVE_DEBOUNCE_MS);
  });
  // The process can be killed right after the app goes to the background, before the debounce fires.
  const appState = AppState.addEventListener('change', (state) => {
    if (state !== 'active') save();
  });
  return () => {
    save();
    appState.remove();
    unsubscribe();
  };
}
