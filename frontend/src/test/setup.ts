import '@testing-library/jest-dom';
import { vi } from 'vitest';

export class MockEventSource {
  static instances: MockEventSource[] = [];

  readonly url: string;
  readonly withCredentials?: boolean;
  private readonly listeners = new Map<string, Array<(event: Event) => void>>();
  onerror: ((event: Event) => void) | null = null;
  closed = false;

  constructor(url: string, init?: EventSourceInit) {
    this.url = url;
    this.withCredentials = init?.withCredentials;
    MockEventSource.instances.push(this);
  }

  addEventListener(type: string, callback: EventListenerOrEventListenerObject): void {
    const fn = typeof callback === 'function' ? callback : (e: Event) => callback.handleEvent(e);
    const existing = this.listeners.get(type) ?? [];
    existing.push(fn);
    this.listeners.set(type, existing);
  }

  removeEventListener(): void {
    // No-op for tests
  }

  dispatchEvent(): boolean {
    return true;
  }

  emit(type: string, data: unknown): void {
    const handlers = this.listeners.get(type) ?? [];
    const evt = new MessageEvent(type, { data: JSON.stringify(data) });
    for (const h of handlers) {
      h(evt);
    }
  }

  close(): void {
    this.closed = true;
  }

  static reset(): void {
    MockEventSource.instances = [];
  }
}

Object.defineProperty(globalThis, 'EventSource', {
  writable: true,
  value: MockEventSource,
});

Object.defineProperty(URL, 'createObjectURL', {
  writable: true,
  value: vi.fn(() => 'blob:mock-invoice-pdf'),
});

Object.defineProperty(URL, 'revokeObjectURL', {
  writable: true,
  value: vi.fn(),
});

HTMLAnchorElement.prototype.click = vi.fn();
