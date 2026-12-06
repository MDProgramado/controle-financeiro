/** Resultado de uma escrita na API: o dado devolvido ou a mensagem para mostrar ao usuário. */
export type ResultadoEscrita<T> = { ok: true; dado: T } | { ok: false; mensagem: string };

function texto(valor: unknown): string | undefined {
  return typeof valor === "string" && valor.trim() ? valor.trim() : undefined;
}

/**
 * Mensagem de uma resposta de erro da API (ProblemDetail). Em 4xx o `detail` explica o que o
 * usuário precisa corrigir; em 5xx pode trazer detalhe interno, então vale o texto genérico.
 */
export function mensagemErroApi(corpo: unknown, status: number, generica: string): string {
  if (status === 401) return "Sessão expirada. Entre novamente.";
  if (status >= 500) return generica;
  const dados = (corpo ?? {}) as { detail?: unknown; erro?: unknown };
  return texto(dados.detail) ?? texto(dados.erro) ?? generica;
}
