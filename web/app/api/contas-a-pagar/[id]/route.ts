import type { NextRequest } from "next/server";
import { encaminharParaApi } from "@/lib/bff";

type Contexto = { params: Promise<{ id: string }> };

function idValido(id: string): boolean {
  return /^\d+$/.test(id);
}

function idInvalido(): Response {
  return Response.json({ erro: "Conta inválida" }, { status: 400 });
}

export async function PATCH(request: NextRequest, { params }: Contexto) {
  const { id } = await params;
  if (!idValido(id)) return idInvalido();
  const corpo = await request.text();

  return encaminharParaApi(`/api/contas-a-pagar/${id}/pagar`, {
    method: "PATCH",
    body: corpo || null,
    contentType: corpo ? "application/json" : null,
    limparCookieEm401: true,
  });
}

/** Edita conta pendente (paga → 409 da API). */
export async function PUT(request: NextRequest, { params }: Contexto) {
  const { id } = await params;
  if (!idValido(id)) return idInvalido();
  const corpo = await request.text();

  return encaminharParaApi(`/api/contas-a-pagar/${id}`, {
    method: "PUT",
    body: corpo || "{}",
    contentType: "application/json",
    limparCookieEm401: true,
  });
}

/** Exclui conta pendente (paga → 409 da API). */
export async function DELETE(_request: NextRequest, { params }: Contexto) {
  const { id } = await params;
  if (!idValido(id)) return idInvalido();

  return encaminharParaApi(`/api/contas-a-pagar/${id}`, {
    method: "DELETE",
    limparCookieEm401: true,
  });
}
