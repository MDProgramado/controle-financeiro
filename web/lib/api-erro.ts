/**
 * A API não respondeu como deveria (timeout, rede, 5xx, URL não configurada). Diferente de sessão
 * inválida: o usuário NÃO deve ir para o login com "sessão expirada"; a página mostra o erro e
 * permite tentar de novo (app/error.tsx).
 */
export class ApiIndisponivelError extends Error {
  /** Status HTTP, quando a API chegou a responder. */
  readonly status?: number;

  constructor(motivo: string, status?: number) {
    super(`API indisponível: ${motivo}`);
    this.name = "ApiIndisponivelError";
    this.status = status;
  }
}
