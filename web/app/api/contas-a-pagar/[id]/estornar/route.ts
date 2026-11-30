import { NextRequest } from "next/server";
import { encaminharParaApi } from "@/lib/bff";

interface RouteContext {
  params: Promise<{ id: string }>;
}

/** Desfaz a baixa da conta: a API exclui o lançamento do pagamento e a conta volta a pendente. */
export async function POST(_request: NextRequest, context: RouteContext) {
  const { id } = await context.params;
  if (!/^\d+$/.test(id)) {
    return Response.json({ erro: "Conta inválida" }, { status: 400 });
  }

  return encaminharParaApi(`/api/contas-a-pagar/${id}/estornar`, { method: "POST" });
}
