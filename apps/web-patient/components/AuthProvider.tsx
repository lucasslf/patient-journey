"use client";

import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from "react";
import { patientApi, type SessionUser } from "../lib/api";

type AuthState = "loading" | "authenticated" | "anonymous";

interface AuthContextValue {
  state: AuthState;
  user: SessionUser | null;
  login: (email: string, password: string) => Promise<SessionUser>;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>("loading");
  const [user, setUser] = useState<SessionUser | null>(null);

  useEffect(() => {
    let cancelled = false;
    const api = patientApi();
    if (!api.hasStoredSession) {
      queueMicrotask(() => {
        if (!cancelled) setState("anonymous");
      });
      return () => {
        cancelled = true;
      };
    }
    api
      .ensureSession()
      .then((sessionUser) => {
        if (cancelled) return;
        setUser(sessionUser);
        setState("authenticated");
      })
      .catch(() => {
        if (cancelled) return;
        setUser(null);
        setState("anonymous");
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const login = useCallback(async (email: string, password: string) => {
    const sessionUser = await patientApi().login(email, password);
    setUser(sessionUser);
    setState("authenticated");
    return sessionUser;
  }, []);

  const logout = useCallback(async () => {
    try {
      await patientApi().logout();
    } finally {
      setUser(null);
      setState("anonymous");
    }
  }, []);

  const value = useMemo(
    () => ({ state, user, login, logout }),
    [state, user, login, logout],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext);
  if (!context) throw new Error("useAuth must be used within AuthProvider");
  return context;
}
