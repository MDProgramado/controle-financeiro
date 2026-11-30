import { NextRequest } from "next/server";
import { encaminharParaApi } from "@/lib/bff";

/** Contas fixas do usuário. */
export async function GET() {
  return encaminharParaApi("/api/contas-recorrentes");
}

/** Nova conta fixa: a validação de verdade (valor, dia, categoria) fica na API. */
export async function POST(request: NextRequest) {
  const corpo = await request.text();
  return encaminharParaApi("/api/contas-recorrentes", {
    method: "POST",
    body: corpo || "{}",
    contentType: "application/json",
    limparCookieEm401: true,
  });
}
