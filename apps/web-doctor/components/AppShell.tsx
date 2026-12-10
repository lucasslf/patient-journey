"use client";

import { useEffect, type ReactNode } from "react";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { ApiError } from "../lib/api";
import { doctorRoutes } from "../lib/routes";
import { useAuth } from "./AuthProvider";

export function AppShell({ children }: { children: ReactNode }) {
  const { state, user, logout } = useAuth();
  const pathname = usePathname();
  const router = useRouter();

  async function handleLogout() {
    await logout().catch(() => undefined);
    router.push(doctorRoutes.login);
  }

  const navItems = [
    { href: doctorRoutes.dashboard, label: "Painel" },
    { href: doctorRoutes.patients, label: "Pacientes" },
    { href: doctorRoutes.search, label: "Busca" },
  ];

  return (
    <div className="app-shell">
      <header className="app-header">
        <Link className="brand" href={doctorRoutes.dashboard}>
          Patient Journey
          <span>área do médico</span>
        </Link>
        {state === "authenticated" && user ? (
          <div className="header-user">
            <span>{user.nome}</span>
            <button className="button button-ghost" type="button" onClick={handleLogout}>
              Sair
            </button>
          </div>
        ) : null}
      </header>
      {state === "authenticated" ? (
        <nav className="app-nav" aria-label="Principal">
          {navItems.map((item) => (
            <Link
              key={item.href}
              href={item.href}
              aria-current={pathname?.startsWith(item.href) ? "page" : undefined}
              className={pathname?.startsWith(item.href) ? "active" : undefined}
            >
              {item.label}
            </Link>
          ))}
        </nav>
      ) : null}
      <main className="page">{children}</main>
    </div>
  );
}

export function ProtectedDoctor({ children }: { children: ReactNode }) {
  const { state } = useAuth();
  const router = useRouter();

  useEffect(() => {
    if (state === "anonymous") router.replace(doctorRoutes.login);
  }, [router, state]);

  if (state !== "authenticated") {
    return (
      <AppShell>
        <p className="notice" role="status">
          Carregando…
        </p>
      </AppShell>
    );
  }
  return <AppShell>{children}</AppShell>;
}

export function ErrorNotice({ error }: { error: unknown }) {
  if (!error) return null;
  const message =
    error instanceof ApiError
      ? error.message
      : error instanceof Error
        ? error.message
        : "Algo não saiu como esperado. Tente novamente.";
  const details = error instanceof ApiError ? error.details : [];
  return (
    <div className="notice notice-error" role="alert">
      <p>{message}</p>
      {details.length > 0 ? (
        <ul>
          {details.map((detail) => (
            <li key={`${detail.campo}-${detail.mensagem}`}>{detail.mensagem}</li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}

export function LoadingNotice({ label = "Carregando…" }: { label?: string }) {
  return (
    <p className="notice" role="status">
      {label}
    </p>
  );
}
