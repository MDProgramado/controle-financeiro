import type { NextRequest } from "next/server";
import { encaminharParaApi } from "@/lib/bff";

type Contexto = { params: Promise<{ id: string }> };

function idInvalido(): Response {
  return Response.json({ erro: "Conta fixa inválida" }, { status: 400 });
}

export async function PUT(request: NextRequest, { params }: Contexto) {
  const { id } = await params;
  if (!/^\d+$/.test(id)) return idInvalido();
  const corpo = await request.text();
  return encaminharParaApi(`/api/contas-recorrentes/${id}`, {
    method: "PUT",
    body: corpo || "{}",
    contentType: "application/json",
    limparCookieEm401: true,
  });
}

export async function DELETE(_request: NextRequest, { params }: Contexto) {
  const { id } = await params;
  if (!/^\d+$/.test(id)) return idInvalido();
  return encaminharParaApi(`/api/contas-recorrentes/${id}`, {
    method: "DELETE",
    limparCookieEm401: true,
  });
}
