import { setRequestLocale } from "next-intl/server";
import { JourneyScreen } from "../../../components/screens/JourneyScreen";

export default async function Page({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  return <JourneyScreen />;
}
