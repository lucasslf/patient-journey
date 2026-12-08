import { DocumentReviewScreen } from "../../../../components/screens/DocumentReviewScreen";

export default async function DocumentReviewPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = await params;
  return <DocumentReviewScreen documentId={id} />;
}
