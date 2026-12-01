export const API_TIMEOUT_MS = 5000;
export const AI_TIMEOUT_MS = 55000;
export const IMPORTACAO_TIMEOUT_MS = 120000;

const CAMINHOS_PERMITIDOS = [
  "/api/auth/me",
  "/api/categorias",
  "/api/lancamentos",
  "/api/ai/chat",
  "/api/ai/rag",
  "/api/importacoes",
  "/api/contas-a-pagar",
  "/api/faturas-cartao",
  "/api/contas-recorrentes",
  "/api/whatsapp/lembrete",
  "/api/usuarios",
  "/api/helpdesk/tickets",
  "/api/admin/helpdesk/tickets",
];

export function urlApiSegura(caminho: string): string | null {
  if (!caminho.startsWith("/api/") || caminho.includes("..") || caminho.includes("//")) {
    return null;
  }

  const permitido = CAMINHOS_PERMITIDOS.some(
    (prefixo) => caminho === prefixo || caminho.startsWith(`${prefixo}/`),
  );

  return permitido ? caminho : null;
}

export function respostaErroBff(status: number, mensagem: string): Response {
  return Response.json(
    { erro: mensagem },
    { status, headers: { "cache-control": "no-store" } },
  );
}
