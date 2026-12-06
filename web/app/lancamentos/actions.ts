"use server";

import {
  criarLancamento,
  criarLote,
  editarLancamento,
  excluirLancamento,
  type LancamentoData,
  type LancamentoRequest,
  type LoteRequest,
} from "@/lib/api";
import type { ResultadoCriacaoLote } from "@/lib/lancamentos";
import type { ResultadoEscrita } from "@/lib/resultado-api";

export type LancamentoRequestCliente = Omit<LancamentoRequest, "valor"> & {
  valor: string;
};

export async function actionCriarLancamento(
  request: LancamentoRequestCliente,
): Promise<ResultadoEscrita<LancamentoData>> {
  return criarLancamento(request);
}

export async function actionEditarLancamento(
  id: number,
  request: LancamentoRequestCliente,
): Promise<ResultadoEscrita<LancamentoData>> {
  return editarLancamento(id, request);
}

export async function actionExcluirLancamento(id: number): Promise<ResultadoEscrita<null>> {
  return excluirLancamento(id);
}

export async function actionCriarLote(
  linhas: LoteRequest["linhas"],
): Promise<ResultadoCriacaoLote> {
  return criarLote({ linhas });
}
