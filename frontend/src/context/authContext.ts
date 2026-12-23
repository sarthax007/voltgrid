import { createContext, useContext } from 'react';
import type { RegisterPayload, UserProfile } from '../api/types';

export interface AuthContextValue {
  user: UserProfile | null;
  loading: boolean;
  sessionExpiredMessage: string | null;
  clearExpiredMessage: () => void;
  login: (identifier: string, password: string) => Promise<UserProfile>;
  register: (payload: RegisterPayload) => Promise<UserProfile>;
  loginWithGoogle: (idToken: string, role?: 'DRIVER' | 'OPERATOR') => Promise<UserProfile>;
  logout: () => Promise<void>;
  refreshUser: () => Promise<void>;
}

export const AuthContext = createContext<AuthContextValue | null>(null);

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used inside AuthProvider');
  }
  return ctx;
}
