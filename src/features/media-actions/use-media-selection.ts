import { useFocusEffect } from 'expo-router';
import { useCallback, useState } from 'react';
import { BackHandler } from 'react-native';

/**
 * Screen-local multi-select by uri. Clears when the screen loses focus or unmounts, and the hardware back button
 * leaves selection mode before it navigates.
 */
export function useMediaSelection() {
  const [selected, setSelected] = useState<ReadonlySet<string>>(() => new Set());
  const isSelecting = selected.size > 0;

  const toggle = useCallback((uri: string) => {
    setSelected((current) => {
      const next = new Set(current);
      if (!next.delete(uri)) next.add(uri);
      return next;
    });
  }, []);

  const selectAll = useCallback((uris: readonly string[]) => setSelected(new Set(uris)), []);
  const clear = useCallback(() => setSelected((current) => (current.size === 0 ? current : new Set())), []);

  useFocusEffect(
    useCallback(() => {
      if (!isSelecting) return undefined;
      const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
        clear();
        return true;
      });
      return () => subscription.remove();
    }, [clear, isSelecting])
  );

  // Blur: drop the selection so it is not there when the user comes back.
  useFocusEffect(useCallback(() => clear, [clear]));

  return { selected, count: selected.size, isSelecting, toggle, selectAll, clear };
}
