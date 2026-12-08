import { setRequestLocale } from "next-intl/server";
import { LibraryScreen } from "../../../components/screens/LibraryScreen";

export default async function Page({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  return <LibraryScreen />;
}
