import { setRequestLocale } from "next-intl/server";
import { HomeScreen } from "../../components/screens/HomeScreen";

export default async function Page({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  return <HomeScreen />;
}
