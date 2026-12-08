import { setRequestLocale } from "next-intl/server";
import { FutureScreen } from "../../../components/screens/FutureScreen";

export default async function Page({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  return <FutureScreen titleKey="linhaDoTempo" descriptionKey="linhaDoTempo" />;
}
