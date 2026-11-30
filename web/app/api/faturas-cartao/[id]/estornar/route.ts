import type { NextRequest } from "next/server";
import { encaminharParaApi } from "@/lib/bff";

type Contexto = { params: Promise<{ id: string }> };

/** Desfaz o pagamento da fatura: exclui os lançamentos e devolve as contas a pendentes. */
export async function POST(_request: NextRequest, { params }: Contexto) {
  const { id } = await params;
  if (!/^\d+$/.test(id)) {
    return Response.json({ erro: "Fatura inválida" }, { status: 400 });
  }
  return encaminharParaApi(`/api/faturas-cartao/${id}/estornar`, {
    method: "POST",
    limparCookieEm401: true,
  });
}
