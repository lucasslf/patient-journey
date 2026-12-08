import { PatientProfileScreen } from "../../../../components/screens/PatientProfileScreen";

export default async function PatientProfilePage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = await params;
  return <PatientProfileScreen patientId={id} />;
}
