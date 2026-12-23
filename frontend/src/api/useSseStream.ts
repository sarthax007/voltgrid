import { useEffect, useRef, useState } from 'react';
import { setGlobalSseStatus } from '../context/sseStatusStore';

export type SseConnectionState = 'idle' | 'connecting' | 'connected' | 'reconnecting' | 'closed';

export interface SseEventMessage {
  event: string;
  data: unknown;
}

interface UseSseStreamOptions {
  url: string | null;
  enabled?: boolean;
  events: string[];
  onMessage: (msg: SseEventMessage) => void;
}

export function useSseStream({
  url,
  enabled = true,
  events,
  onMessage,
}: UseSseStreamOptions): SseConnectionState {
  const [status, setStatus] = useState<SseConnectionState>('idle');
  const onMessageRef = useRef(onMessage);
  onMessageRef.current = onMessage;
  const eventsKey = events.join(',');

  useEffect(() => {
    if (!enabled || !url || typeof EventSource === 'undefined') {
      setStatus('idle');
      setGlobalSseStatus('idle');
      return;
    }

    let cancelled = false;
    let source: EventSource | null = null;
    let retryTimer: number | null = null;
    let attempt = 0;

    const connect = () => {
      if (cancelled) {
        return;
      }
      setStatus(attempt === 0 ? 'connecting' : 'reconnecting');
      setGlobalSseStatus(attempt === 0 ? 'connecting' : 'reconnecting');

      source = new EventSource(url, { withCredentials: true });

      source.addEventListener('connected', () => {
        if (!cancelled) {
          attempt = 0;
          setStatus('connected');
          setGlobalSseStatus('connected');
        }
      });

      const eventList = eventsKey.split(',').filter(Boolean);
      for (const eventName of eventList) {
        source.addEventListener(eventName, (ev: Event) => {
          if (cancelled) {
            return;
          }
          const msgEvent = ev as MessageEvent<string>;
          try {
            const parsed: unknown = msgEvent.data ? JSON.parse(msgEvent.data) : {};
            onMessageRef.current({ event: eventName, data: parsed });
          } catch {
            onMessageRef.current({ event: eventName, data: msgEvent.data });
          }
          if (eventName === 'session.completed') {
            setStatus('closed');
            setGlobalSseStatus('idle');
            source?.close();
          }
        });
      }

      source.onerror = () => {
        source?.close();
        if (cancelled) {
          return;
        }
        attempt += 1;
        setStatus('reconnecting');
        setGlobalSseStatus('reconnecting');
        const delayMs = Math.min(10000, 1000 * Math.pow(2, Math.min(4, attempt - 1)));
        retryTimer = window.setTimeout(connect, delayMs);
      };
    };

    connect();

    return () => {
      cancelled = true;
      if (retryTimer !== null) {
        window.clearTimeout(retryTimer);
      }
      source?.close();
      setGlobalSseStatus('idle');
    };
  }, [url, enabled, eventsKey]);

  return status;
}
