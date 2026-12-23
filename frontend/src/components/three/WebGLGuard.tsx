import { Component, useMemo, type ReactNode } from 'react';

function isWebGLAvailable(): boolean {
  if (typeof window === 'undefined' || typeof WebGLRenderingContext === 'undefined') {
    return false;
  }
  try {
    const canvas = document.createElement('canvas');
    return Boolean(canvas.getContext('webgl2') || canvas.getContext('webgl'));
  } catch {
    return false;
  }
}

interface ErrorBoundaryProps {
  fallback: ReactNode;
  children: ReactNode;
}

interface ErrorBoundaryState {
  hasError: boolean;
}

class WebGLErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  state: ErrorBoundaryState = { hasError: false };

  static getDerivedStateFromError(): ErrorBoundaryState {
    return { hasError: true };
  }

  render() {
    if (this.state.hasError) {
      return this.props.fallback;
    }
    return this.props.children;
  }
}

export function WebGLGuard({ fallback, children }: { fallback: ReactNode; children: ReactNode }) {
  const supported = useMemo(() => isWebGLAvailable(), []);
  if (!supported) {
    return <>{fallback}</>;
  }
  return <WebGLErrorBoundary fallback={fallback}>{children}</WebGLErrorBoundary>;
}
