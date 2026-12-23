import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import { authApi, registerSessionExpiredHandler } from '../api/bffClient';
import type { RegisterPayload, UserProfile } from '../api/types';
import { AuthContext } from './authContext';

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<UserProfile | null>(null);
  const [loading, setLoading] = useState<boolean>(true);
  const [sessionExpiredMessage, setSessionExpiredMessage] = useState<string | null>(null);

  const refreshUser = useCallback(async () => {
    try {
      const profile = await authApi.me();
      setUser(profile);
    } catch {
      setUser(null);
    }
  }, []);

  useEffect(() => {
    let active = true;
    (async () => {
      try {
        const profile = await authApi.me();
        if (active) {
          setUser(profile);
        }
      } catch {
        if (active) {
          setUser(null);
        }
      } finally {
        if (active) {
          setLoading(false);
        }
      }
    })();

    registerSessionExpiredHandler(() => {
      setUser(null);
      setSessionExpiredMessage('Your session expired. Please sign in again to continue.');
    });

    return () => {
      active = false;
      registerSessionExpiredHandler(null);
    };
  }, []);

  const login = useCallback(async (identifier: string, password: string) => {
    const res = await authApi.login({ identifier, password });
    setUser(res.user);
    setSessionExpiredMessage(null);
    return res.user;
  }, []);

  const register = useCallback(async (payload: RegisterPayload) => {
    const res = await authApi.register(payload);
    setUser(res.user);
    setSessionExpiredMessage(null);
    return res.user;
  }, []);

  const loginWithGoogle = useCallback(
    async (idToken: string, role?: 'DRIVER' | 'OPERATOR') => {
      const res = await authApi.googleLogin(idToken, role);
      setUser(res.user);
      setSessionExpiredMessage(null);
      await refreshUser();
      return res.user;
    },
    [refreshUser],
  );

  const logout = useCallback(async () => {
    try {
      await authApi.logout();
    } finally {
      setUser(null);
      setSessionExpiredMessage(null);
    }
  }, []);

  const clearExpiredMessage = useCallback(() => {
    setSessionExpiredMessage(null);
  }, []);

  const value = useMemo(
    () => ({
      user,
      loading,
      sessionExpiredMessage,
      clearExpiredMessage,
      login,
      register,
      loginWithGoogle,
      logout,
      refreshUser,
    }),
    [
      user,
      loading,
      sessionExpiredMessage,
      clearExpiredMessage,
      login,
      register,
      loginWithGoogle,
      logout,
      refreshUser,
    ],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
