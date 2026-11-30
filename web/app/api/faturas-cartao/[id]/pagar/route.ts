import type { NextRequest } from "next/server";
import { encaminharParaApi } from "@/lib/bff";

type Contexto = { params: Promise<{ id: string }> };

/** Paga todas as contas pendentes da fatura (um lançamento por categoria). */
export async function POST(_request: NextRequest, { params }: Contexto) {
  const { id } = await params;
  if (!/^\d+$/.test(id)) {
    return Response.json({ erro: "Fatura inválida" }, { status: 400 });
  }
  return encaminharParaApi(`/api/faturas-cartao/${id}/pagar`, {
    method: "POST",
    limparCookieEm401: true,
  });
}
