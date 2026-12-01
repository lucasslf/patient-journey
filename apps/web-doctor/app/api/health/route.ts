import { NextResponse } from "next/server";

// Health check do ALB (target group da web). Não exige autenticação e não
// toca em banco nem API — só prova que o processo Next.js responde.
// Com basePath /medico, esta rota é servida em /medico/api/health.
export async function GET() {
  return NextResponse.json({ status: "ok" });
}
