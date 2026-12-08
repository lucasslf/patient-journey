import type { ReactNode } from "react";
import { NextIntlClientProvider } from "next-intl";
import { getMessages, setRequestLocale } from "next-intl/server";
import { notFound } from "next/navigation";
import { routing } from "../../i18n/routing";
import RegisterSW from "../../components/RegisterSW";
import { AuthProvider } from "../../components/AuthProvider";

export function generateStaticParams() {
  return routing.locales.map((locale) => ({ locale }));
}

export default async function LocaleLayout({
  children,
  params,
}: {
  children: ReactNode;
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  if (!routing.locales.includes(locale as "pt-BR")) {
    notFound();
  }

  // Obrigatório para renderização estática (output: "export"): sem ele o
  // next-intl lê o idioma dos headers e a página vira dinâmica.
  setRequestLocale(locale);

  const messages = await getMessages();

  return (
    <NextIntlClientProvider messages={messages}>
      <AuthProvider>
        <RegisterSW />
        {children}
      </AuthProvider>
    </NextIntlClientProvider>
  );
}
