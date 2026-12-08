import { setRequestLocale } from "next-intl/server";
import { EventFormScreen } from "../../../../components/screens/EventFormScreen";

export default async function Page({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  return <EventFormScreen />;
}
