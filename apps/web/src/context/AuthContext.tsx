import React, { createContext, useContext, useEffect, useMemo, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { onAuthStateChanged, signInWithPopup, signOut, type User } from 'firebase/auth';
import { setAuthHeaderProvider } from '../lib/api';
import { firebaseAuth, googleProvider } from '../lib/firebase';

export type WebAuthMode = 'firebase' | 'dev';

interface AuthContextValue {
  mode: WebAuthMode;
  loading: boolean;
  isAuthenticated: boolean;
  email: string | null;
  displayName: string | null;
  avatarUrl: string | null;
  error: string | null;
  signInWithGoogle: () => Promise<void>;
  signInDev: (email: string) => void;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);
const DEV_EMAIL_STORAGE_KEY = 'counter_app_dev_email';

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const queryClient = useQueryClient();
  const mode: WebAuthMode = import.meta.env.VITE_AUTH_MODE === 'dev' ? 'dev' : 'firebase';
  const [fbUser, setFbUser] = useState<User | null>(null);
  const [devEmail, setDevEmail] = useState<string | null>(() => {
    if (mode !== 'dev') return null;
    return (
      localStorage.getItem(DEV_EMAIL_STORAGE_KEY) ||
      import.meta.env.VITE_DEV_DEFAULT_EMAIL ||
      'atolopko@gmail.com'
    );
  });
  const [loading, setLoading] = useState(mode === 'firebase');
  const [error, setError] = useState<string | null>(null);

  // Register dev auth header synchronously during render so initial child queries (e.g. GET /api/v1/me)
  // never fire before AuthProvider's useEffect runs.
  if (mode === 'dev') {
    setAuthHeaderProvider(async (): Promise<Record<string, string>> => {
      if (!devEmail) return {};
      return { 'X-Dev-User-Email': devEmail };
    });
  }

  useEffect(() => {
    if (mode === 'dev') {
      setLoading(false);
      return;
    }

    const unsub = onAuthStateChanged(firebaseAuth, (user) => {
      setFbUser(user);
      setAuthHeaderProvider(async (): Promise<Record<string, string>> => {
        if (!user) return {};
        const token = await user.getIdToken();
        return { Authorization: `Bearer ${token}` };
      });
      setLoading(false);
    });
    return unsub;
  }, [mode, devEmail]);

  const value = useMemo<AuthContextValue>(
    () => ({
      mode,
      loading,
      isAuthenticated: mode === 'dev' ? Boolean(devEmail) : Boolean(fbUser),
      email: mode === 'dev' ? devEmail : (fbUser?.email ?? null),
      displayName:
        mode === 'dev'
          ? (devEmail?.split('@')[0] ?? 'Local Dev')
          : (fbUser?.displayName ?? fbUser?.email ?? null),
      avatarUrl: mode === 'dev' ? null : (fbUser?.photoURL ?? null),
      error,
      signInWithGoogle: async () => {
        setError(null);
        try {
          await signInWithPopup(firebaseAuth, googleProvider);
        } catch (err) {
          setError(err instanceof Error ? err.message : 'Google Sign-In failed');
        }
      },
      signInDev: (email: string) => {
        const clean = email.trim().toLowerCase();
        localStorage.setItem(DEV_EMAIL_STORAGE_KEY, clean);
        setDevEmail(clean);
      },
      logout: async () => {
        queryClient.clear();
        if (mode === 'dev') {
          localStorage.removeItem(DEV_EMAIL_STORAGE_KEY);
          setDevEmail(null);
        } else {
          await signOut(firebaseAuth);
        }
      }
    }),
    [mode, loading, devEmail, fbUser, error, queryClient]
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider');
  return ctx;
}
