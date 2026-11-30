import { NextRequest } from "next/server";
import { encaminharParaApi } from "@/lib/bff";

export async function GET(request: NextRequest) {
  return encaminharParaApi("/api/contas-a-pagar", {
    query: new URL(request.url).searchParams,
  });
}

/** Nova conta manual: a validação de verdade (valor, categoria, parcelas) fica na API. */
export async function POST(request: NextRequest) {
  const corpo = await request.text();
  return encaminharParaApi("/api/contas-a-pagar", {
    method: "POST",
    body: corpo || "{}",
    contentType: "application/json",
    limparCookieEm401: true,
  });
}
