import { setRequestLocale } from "next-intl/server";
import { TimelineScreen } from "../../../components/screens/TimelineScreen";

export default async function Page({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  return <TimelineScreen />;
}
