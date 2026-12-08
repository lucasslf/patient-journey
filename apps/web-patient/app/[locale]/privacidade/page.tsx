import { setRequestLocale } from "next-intl/server";
import { PrivacyScreen } from "../../../components/screens/PrivacyScreen";

export default async function Page({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  return <PrivacyScreen />;
}
