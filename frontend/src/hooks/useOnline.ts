import { onlineManager } from '@tanstack/react-query';
import { useSyncExternalStore } from 'react';

const subscribe = (listener: () => void) => onlineManager.subscribe(listener);
const isOnline = () => onlineManager.isOnline();

/**
 * Whether the browser has a network connection. Asks TanStack Query instead of `navigator.onLine`, so
 * that the offline screen goes away in the same moment as the paused queries continue.
 */
export function useOnline(): boolean {
  return useSyncExternalStore(subscribe, isOnline);
}
