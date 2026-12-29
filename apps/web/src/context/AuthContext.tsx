import React, { createContext, useContext, useEffect, useMemo, useRef, useState } from 'react';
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

function safeGetDevEmail(): string | null {
  try {
    return localStorage.getItem(DEV_EMAIL_STORAGE_KEY);
  } catch {
    return null;
  }
}

function safeSetDevEmail(email: string): void {
  try {
    localStorage.setItem(DEV_EMAIL_STORAGE_KEY, email);
  } catch {
    // Ignore storage errors (e.g., SecurityError / QuotaExceededError)
  }
}

function safeRemoveDevEmail(): void {
  try {
    localStorage.removeItem(DEV_EMAIL_STORAGE_KEY);
  } catch {
    // Ignore storage errors
  }
}

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const queryClient = useQueryClient();
  const mode: WebAuthMode = import.meta.env.VITE_AUTH_MODE === 'dev' ? 'dev' : 'firebase';
  const [fbUser, setFbUser] = useState<User | null>(null);
  const prevFbUidRef = useRef<string | null>(null);
  const [devEmail, setDevEmail] = useState<string | null>(() => {
    if (mode !== 'dev') return null;
    return (
      safeGetDevEmail() ||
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
      const nextUid = user?.uid ?? null;
      if (prevFbUidRef.current !== null && prevFbUidRef.current !== nextUid) {
        queryClient.clear();
      }
      prevFbUidRef.current = nextUid;
      setFbUser(user);
      setAuthHeaderProvider(async (forceRefresh?: boolean): Promise<Record<string, string>> => {
        if (!user) return {};
        const token = await user.getIdToken(Boolean(forceRefresh));
        return { Authorization: `Bearer ${token}` };
      });
      setLoading(false);
    });
    return unsub;
  }, [mode, devEmail, queryClient]);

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
        safeSetDevEmail(clean);
        setAuthHeaderProvider(async (): Promise<Record<string, string>> =>
          clean ? { 'X-Dev-User-Email': clean } : {}
        );
        setDevEmail(clean);
      },
      logout: async () => {
        setAuthHeaderProvider(async () => ({}));
        await queryClient.cancelQueries();
        if (mode === 'dev') {
          safeRemoveDevEmail();
          setDevEmail(null);
        } else {
          prevFbUidRef.current = null;
          await signOut(firebaseAuth);
        }
        queryClient.clear();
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
