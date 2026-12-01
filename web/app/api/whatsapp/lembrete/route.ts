import { NextRequest } from "next/server";
import { encaminharParaApi } from "@/lib/bff";

/** Preferência do lembrete de vencimento pelo WhatsApp do usuário logado. */
export async function GET() {
  return encaminharParaApi("/api/whatsapp/lembrete");
}

/** Liga ou desliga o lembrete: a API usa só o usuário do token, nunca o do corpo. */
export async function PUT(request: NextRequest) {
  const corpo = await request.text();
  return encaminharParaApi("/api/whatsapp/lembrete", {
    method: "PUT",
    body: corpo || "{}",
    contentType: "application/json",
    limparCookieEm401: true,
  });
}
