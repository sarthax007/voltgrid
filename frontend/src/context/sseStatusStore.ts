import { useSyncExternalStore } from 'react';
import type { SseConnectionState } from '../api/useSseStream';

let currentSseStatus: SseConnectionState = 'idle';
const listeners = new Set<() => void>();

export function setGlobalSseStatus(status: SseConnectionState): void {
  if (currentSseStatus === status) {
    return;
  }
  currentSseStatus = status;
  listeners.forEach((l) => l());
}

export function useGlobalSseStatus(): SseConnectionState {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    () => currentSseStatus,
    () => 'idle',
  );
}
