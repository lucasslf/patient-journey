import { setRequestLocale } from "next-intl/server";
import { UploadScreen } from "../../../../components/screens/UploadScreen";

export default async function Page({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  return <UploadScreen />;
}
