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
import { doctorApi, type SessionUser } from "../lib/api";

type AuthState = "loading" | "authenticated" | "anonymous";

interface AuthContextValue {
  state: AuthState;
  user: SessionUser | null;
  login: (email: string, password: string) => Promise<SessionUser>;
  logout: () => Promise<void>;
  markPasswordChanged: () => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>("loading");
  const [user, setUser] = useState<SessionUser | null>(null);

  useEffect(() => {
    let cancelled = false;
    // Restore from the HttpOnly refresh cookie; 401 means anonymous.
    doctorApi()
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
    const sessionUser = await doctorApi().login(email, password);
    setUser(sessionUser);
    setState("authenticated");
    return sessionUser;
  }, []);

  const logout = useCallback(async () => {
    try {
      await doctorApi().logout();
    } finally {
      setUser(null);
      setState("anonymous");
    }
  }, []);

  const markPasswordChanged = useCallback(() => {
    setUser((current) =>
      current ? { ...current, mustChangePassword: false } : current,
    );
  }, []);

  const value = useMemo(
    () => ({ state, user, login, logout, markPasswordChanged }),
    [state, user, login, logout, markPasswordChanged],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext);
  if (!context) throw new Error("useAuth must be used within AuthProvider");
  return context;
}
