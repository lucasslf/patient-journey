// Doctor routes are locale-prefixed; Next adds the /medico basePath.
export const doctorRoutes = {
  home: "/pt-BR",
  login: "/pt-BR/login",
  dashboard: "/pt-BR/dashboard",
  patients: "/pt-BR/pacientes",
  search: "/pt-BR/busca",
  patient: (patientId: string) => `/pt-BR/pacientes/${encodeURIComponent(patientId)}`,
  document: (documentId: string) => `/pt-BR/documentos/${encodeURIComponent(documentId)}`,
} as const;
