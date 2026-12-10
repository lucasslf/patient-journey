"use client";

import { useEffect } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { doctorRoutes } from "../../lib/routes";
import { AppShell, LoadingNotice } from "../AppShell";
import { useAuth } from "../AuthProvider";

export function HomeScreen() {
  const { state } = useAuth();
  const router = useRouter();

  useEffect(() => {
    if (state === "authenticated") router.replace(doctorRoutes.dashboard);
  }, [router, state]);

  if (state !== "anonymous") {
    return (
      <AppShell>
        <LoadingNotice />
      </AppShell>
    );
  }

  return (
    <AppShell>
      <section className="hero card">
        <p className="eyebrow">Patient Journey</p>
        <h1>Área do médico</h1>
        <p>
          Pacientes vinculados, documentos organizados, linha do tempo compartilhada e
          perfil clínico em um só lugar.
        </p>
        <Link className="button button-primary" href={doctorRoutes.login}>
          Entrar
        </Link>
      </section>
    </AppShell>
  );
}
