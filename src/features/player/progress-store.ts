import { useSyncExternalStore } from 'react';

export type Progress = { position: number; duration: number };

/** Playback progress outside React state, so a 4 Hz position feed does not re-render the player tree. */
export type ProgressStore = {
  get: () => Progress;
  set: (next: Progress) => void;
  subscribe: (listener: () => void) => () => void;
};

export function createProgressStore(initial: Progress = { position: 0, duration: 0 }): ProgressStore {
  let current = initial;
  const listeners = new Set<() => void>();
  return {
    get: () => current,
    set: (next) => {
      if (next.position === current.position && next.duration === current.duration) return;
      current = { position: next.position, duration: next.duration };
      listeners.forEach((listener) => listener());
    },
    subscribe: (listener) => {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
  };
}

/**
 * Reads a derived value of the progress. `select` must return a primitive (or otherwise stable) value; the
 * component re-renders only when that value changes, e.g. once a second for a formatted time.
 */
export function useProgressValue<T extends string | number | boolean>(
  store: ProgressStore,
  select: (progress: Progress) => T
): T {
  return useSyncExternalStore(
    store.subscribe,
    () => select(store.get()),
    () => select(store.get())
  );
}
