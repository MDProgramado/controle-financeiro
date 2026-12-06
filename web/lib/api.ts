import { cache } from "react";
import { cookies } from "next/headers";
import { unstable_rethrow } from "next/navigation";
import { ApiIndisponivelError } from "./api-erro";
import { urlApiServidor } from "./api-url";
import { API_TIMEOUT_MS } from "./bff-helpers";
import { idValido } from "./ids";
import type { ValorMonetario } from "./money";
import { resultadoErroLote, type ResultadoCriacaoLote } from "./lancamentos";
import type { Grupo503020 } from "./grupos-503020";
import { mensagemErroApi, type ResultadoEscrita } from "./resultado-api";
import type { MesSerie } from "./serie-mensal";

export { ApiIndisponivelError };

function fetchApi(url: string, init: RequestInit = {}): Promise<Response> {
  return fetch(url, {
    ...init,
    cache: "no-store",
    signal: AbortSignal.timeout(API_TIMEOUT_MS),
  });
}

/** Só 401/403 significam sessão inválida; o resto é falha da API, não do usuário. */
export function sessaoInvalida(status: number): boolean {
  return status === 401 || status === 403;
}

async function tokenDaSessao(): Promise<string | undefined> {
  return (await cookies()).get("sess")?.value; // Next 16: acesso SOMENTE assíncrono
}

/**
 * Leitura na API para montar página. `null` só sem cookie ou com 401/403; qualquer outra falha
 * lança {@link ApiIndisponivelError}, para uma queda da API não parecer "sem dados".
 */
export async function buscarNaApi<T>(
  caminho: string,
  token: string | undefined,
): Promise<T | null> {
  if (!token) return null;
  const apiUrl = urlApiServidor();
  if (!apiUrl) throw new ApiIndisponivelError("API_URL não configurada");

  let res: Response;
  try {
    res = await fetchApi(`${apiUrl}${caminho}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  } catch (erro) {
    unstable_rethrow(erro);
    throw new ApiIndisponivelError("sem resposta");
  }
  if (sessaoInvalida(res.status)) return null;
  if (!res.ok) throw new ApiIndisponivelError(`HTTP ${res.status}`, res.status);
  try {
    return (await res.json()) as T;
  } catch (erro) {
    unstable_rethrow(erro);
    throw new ApiIndisponivelError("resposta ilegível");
  }
}

/** Escrita na API: nunca lança; em 4xx a mensagem é a da API, no resto é a `generica`. */
export async function enviarParaApi<T>(
  metodo: "POST" | "PUT" | "DELETE",
  caminho: string,
  token: string | undefined,
  generica: string,
  corpo?: unknown,
): Promise<ResultadoEscrita<T>> {
  if (!token) return { ok: false, mensagem: "Sessão expirada. Entre novamente." };
  const apiUrl = urlApiServidor();
  if (!apiUrl) return { ok: false, mensagem: generica };

  try {
    const res = await fetchApi(`${apiUrl}${caminho}`, {
      method: metodo,
      headers: {
        Authorization: `Bearer ${token}`,
        ...(corpo === undefined ? {} : { "Content-Type": "application/json" }),
      },
      body: corpo === undefined ? undefined : JSON.stringify(corpo),
    });
    if (!res.ok) {
      const erro = await res.json().catch(() => null);
      return { ok: false, mensagem: mensagemErroApi(erro, res.status, generica) };
    }
    return { ok: true, dado: (res.status === 204 ? null : await res.json()) as T };
  } catch (erro) {
    unstable_rethrow(erro);
    return { ok: false, mensagem: generica };
  }
}

/** Shape de `GET /api/auth/me` (contrato da API — plano 02). */
export type SessionUser = {
  email: string;
  empresa_id: number;
  role: "ADMIN" | "USER";
};

/**
 * Server-side (Server Component): lê o cookie "sess" e valida a sessão chamando
 * a API diretamente com `Authorization: Bearer` — mesma autenticação das rotas
 * BFF (D-02/P4). `API_URL` é server-only: este módulo nunca é importado pelo
 * browser.
 *
 * Escolha documentada no SUMMARY: chamada direta à API em vez de self-fetch da
 * rota `/api/me` (evita roundtrip HTTP interno durante o render; o contrato é
 * idêntico).
 *
 * Retorna `null` só quando a sessão é inválida (sem cookie, 401/403): o chamador manda para o
 * login. API fora do ar, lenta (cold start da Render) ou com 5xx lança {@link ApiIndisponivelError}
 * — o usuário logado não é deslogado por causa disso.
 *
 * `cache()` do React: layout e página do mesmo render dividem uma única chamada.
 */
export const getMe = cache(
  async (): Promise<SessionUser | null> =>
    buscarNaApi<SessionUser>("/api/auth/me", await tokenDaSessao()),
);

/** Para o layout: nunca derruba a página inteira; sem usuário, a página decide. */
export async function getMeSemFalhar(): Promise<SessionUser | null> {
  try {
    return await getMe();
  } catch (erro) {
    unstable_rethrow(erro); // sinais do Next (cookies() no prerender, redirect) seguem adiante
    console.error("getMe falhou no layout", erro instanceof Error ? erro.name : "");
    return null;
  }
}

/** Shape de `GET /api/dashboard?ano=&mes=` (contrato da API — plano 03-01). */
export type DashboardData = {
  totalEntradas: ValorMonetario;
  totalSaidas: ValorMonetario;
  saldo: ValorMonetario;
  variacaoEntradas: ValorMonetario;
  variacaoSaidas: ValorMonetario;
  variacaoSaldo: ValorMonetario;
  percentualEntradas: string;
  percentualSaidas: string;
  percentualSaldo: string;
  categorias: Array<{ id: number; nome: string; total: ValorMonetario }>;
};

/**
 * Server-side (Server Component): busca os dados agregados do dashboard para
 * um mês específico. Segue o mesmo padrão de `getMe()`: lê o cookie "sess",
 * envia `Authorization: Bearer <token>` e usa `cache: "no-store"`.
 *
 * Retorna `null` só com sessão inválida (sem cookie, 401/403). Outras falhas lançam
 * {@link ApiIndisponivelError}.
 */
export async function getDashboard(
  ano: number,
  mes: number,
): Promise<DashboardData | null> {
  return buscarNaApi(`/api/dashboard?ano=${ano}&mes=${mes}`, await tokenDaSessao());
}

/** Entradas e saídas dos últimos `meses` meses, terminando em ano/mes (gráfico do dashboard). */
export async function getSerieDashboard(
  ano: number,
  mes: number,
  meses: number,
): Promise<MesSerie[] | null> {
  return buscarNaApi(
    `/api/dashboard/serie?ano=${ano}&mes=${mes}&meses=${meses}`,
    await tokenDaSessao(),
  );
}

/** Shape de `GET /api/lancamentos?ano=&mes=` (contrato da API — plano 03-04). */
export type LancamentoData = {
  id: number;
  tipo: string;
  valor: ValorMonetario;
  data: string;
  descricao: string;
  categoriaNome: string;
  categoriaTipo: string;
};

/** Shape de entrada para criar/editar lançamento (plano 03-04). */
export type LancamentoRequest = {
  categoriaId: number;
  tipo: string;
  valor: string;
  data: string;
  descricao?: string;
};

/**
 * Server-side: lista lançamentos de um mês (GET /api/lancamentos?ano=&mes=).
 * Segue o padrão de `getMe()`: null só com sessão inválida; outra falha lança.
 */
export async function getLancamentos(
  ano: number,
  mes: number,
): Promise<{ lancamentos: LancamentoData[]; total: number } | null> {
  return buscarNaApi(`/api/lancamentos?ano=${ano}&mes=${mes}`, await tokenDaSessao());
}

const ERRO_CRIAR_LANCAMENTO = "Erro ao criar lançamento. Tente novamente.";
const ERRO_EDITAR_LANCAMENTO = "Erro ao editar lançamento. Tente novamente.";
const ERRO_EXCLUIR_LANCAMENTO = "Erro ao excluir lançamento. Tente novamente.";

/** POST /api/lancamentos — cria lançamento. */
export async function criarLancamento(
  request: LancamentoRequest,
): Promise<ResultadoEscrita<LancamentoData>> {
  return enviarParaApi(
    "POST",
    "/api/lancamentos",
    await tokenDaSessao(),
    ERRO_CRIAR_LANCAMENTO,
    request,
  );
}

/** PUT /api/lancamentos/{id} — edita lançamento. */
export async function editarLancamento(
  id: number,
  request: LancamentoRequest,
): Promise<ResultadoEscrita<LancamentoData>> {
  if (!idValido(id)) return { ok: false, mensagem: ERRO_EDITAR_LANCAMENTO };
  return enviarParaApi(
    "PUT",
    `/api/lancamentos/${id}`,
    await tokenDaSessao(),
    ERRO_EDITAR_LANCAMENTO,
    request,
  );
}

/** Shape de entrada para lote de lançamentos (POST /api/lancamentos/lote). */
export type LancamentoLinha = {
  categoriaId: number;
  tipo: string;
  valor: string;
  data: string;
  descricao?: string;
};

export type LoteRequest = {
  linhas: LancamentoLinha[];
};

export async function criarLote(lote: LoteRequest): Promise<ResultadoCriacaoLote> {
  const cookieStore = await cookies();
  const token = cookieStore.get("sess")?.value;
  if (!token) return { ok: false, mensagem: "Sessão expirada" };
  const apiUrl = urlApiServidor();
  if (!apiUrl) return { ok: false, mensagem: "API não configurada" };

  try {
    const res = await fetchApi(`${apiUrl}/api/lancamentos/lote`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify(lote),
      cache: "no-store",
    });

    if (!res.ok) {
      const corpo = await res.json().catch(() => ({}));
      return resultadoErroLote(corpo, res.status);
    }

    const criados = (await res.json()) as LancamentoData[];
    return { ok: true, criados: Array.isArray(criados) ? criados.length : 0 };
  } catch {
    return { ok: false, mensagem: "Não foi possível salvar o lote." };
  }
}

/** Shape de entrada para chat com IA (POST /api/ai/chat). */
export type AiChatRequest = {
  mensagem: string;
  historico: Array<{ role: string; content: string }>;
  sessionId?: string;
};

/** Shape de resposta do chat com IA (POST /api/ai/chat). */
export type AiChatResponse = {
  intent: "consulta" | "lancamento" | "esclarecimento";
  resposta: string;
  dados?: Array<{ label: string; valor: number }>;
  proposta?: {
    tipo: "ENTRADA" | "SAIDA";
    valor: number;
    data: string;
    categoriaId: string | null;
    categoriaSugerida?: string;
    descricao?: string;
  };
  opcoes?: string[];
};

/** POST /api/ai/chat — envia mensagem para a IA e obtém resposta estruturada. */
export async function chatComIA(
  request: AiChatRequest,
): Promise<AiChatResponse | null> {
  const cookieStore = await cookies();
  const token = cookieStore.get("sess")?.value;
  if (!token) return null;
  const apiUrl = urlApiServidor();
  if (!apiUrl) return null;

  try {
    const res = await fetchApi(`${apiUrl}/api/ai/chat`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify(request),
      cache: "no-store",
    });
    if (!res.ok) return null;
    return (await res.json()) as AiChatResponse;
  } catch {
    return null;
  }
}

/** DELETE /api/lancamentos/{id} — exclui lançamento. */
export async function excluirLancamento(id: number): Promise<ResultadoEscrita<null>> {
  if (!idValido(id)) return { ok: false, mensagem: ERRO_EXCLUIR_LANCAMENTO };
  return enviarParaApi(
    "DELETE",
    `/api/lancamentos/${id}`,
    await tokenDaSessao(),
    ERRO_EXCLUIR_LANCAMENTO,
  );
}

/** Shape de `GET /api/categorias` (contrato da API — plano 03-04). */
export type CategoriaData = {
  id: number;
  nome: string;
  tipo: string;
  pessoal: boolean;
  ativo: boolean;
};

/** Shape de entrada para criar/editar categoria (plano 03-04). */
export type CategoriaRequest = {
  nome: string;
  tipo: string;
  pessoal: boolean;
};

/**
 * Server-side: lista categorias do tenant (GET /api/categorias).
 * Segue o padrão de `getMe()`: null só com sessão inválida; outra falha lança.
 */
export async function getCategorias(): Promise<CategoriaData[] | null> {
  return buscarNaApi("/api/categorias", await tokenDaSessao());
}

const ERRO_CRIAR_CATEGORIA = "Não foi possível criar a categoria.";
const ERRO_EDITAR_CATEGORIA = "Não foi possível atualizar a categoria.";
const ERRO_DESATIVAR_CATEGORIA = "Não foi possível desativar a categoria.";

/** POST /api/categorias — cria categoria (ADMIN-only no backend). */
export async function criarCategoria(
  request: CategoriaRequest,
): Promise<ResultadoEscrita<CategoriaData>> {
  return enviarParaApi(
    "POST",
    "/api/categorias",
    await tokenDaSessao(),
    ERRO_CRIAR_CATEGORIA,
    request,
  );
}

/** PUT /api/categorias/{id} — edita categoria (ADMIN-only no backend). */
export async function editarCategoria(
  id: number,
  request: CategoriaRequest,
): Promise<ResultadoEscrita<CategoriaData>> {
  if (!idValido(id)) return { ok: false, mensagem: ERRO_EDITAR_CATEGORIA };
  return enviarParaApi(
    "PUT",
    `/api/categorias/${id}`,
    await tokenDaSessao(),
    ERRO_EDITAR_CATEGORIA,
    request,
  );
}

/** DELETE /api/categorias/{id} — desativa categoria (soft delete, ADMIN-only no backend). */
export async function desativarCategoria(id: number): Promise<ResultadoEscrita<null>> {
  if (!idValido(id)) return { ok: false, mensagem: ERRO_DESATIVAR_CATEGORIA };
  return enviarParaApi(
    "DELETE",
    `/api/categorias/${id}`,
    await tokenDaSessao(),
    ERRO_DESATIVAR_CATEGORIA,
  );
}

export type CategoriaGrupo503020Data = {
  categoriaId: number;
  nome: string;
  tipo: string;
  grupo: Grupo503020;
  padrao: boolean;
};

/** A API só libera para ADMIN: para USER o 403 (null) é normal e NÃO significa sessão inválida. */
export async function getGrupos503020(): Promise<CategoriaGrupo503020Data[] | null> {
  return buscarNaApi("/api/categorias/grupos-503020", await tokenDaSessao());
}

const ERRO_SALVAR_GRUPO = "Tente novamente.";

export async function salvarGrupo503020(
  categoriaId: number,
  grupo: Grupo503020,
): Promise<ResultadoEscrita<CategoriaGrupo503020Data>> {
  if (!idValido(categoriaId)) return { ok: false, mensagem: ERRO_SALVAR_GRUPO };
  return enviarParaApi(
    "PUT",
    `/api/categorias/grupos-503020/${categoriaId}`,
    await tokenDaSessao(),
    ERRO_SALVAR_GRUPO,
    { grupo },
  );
}

/* ============================ Importação de PDFs (fase 5) ============================ */

/**
 * Alerta do resumo analítico (D-26). `tipo` é estável para o frontend; valores
 * conhecidos hoje: DUPLICIDADE, DIVERGENCIA_FATURA, FATURA_NO_EXTRATO,
 * CATEGORIA_REVISAR, GASTO_ATIPICO.
 */
export type AlertaImportacao = {
  tipo: string;
  severidade: string; // ALTA | MEDIA
  mensagem: string;
};

/** Gasto bem acima da mediana da própria categoria (D-27). */
export type GastoAtipicoImportacao = {
  categoria: string;
  valor: number;
  media: number;
  descricao: string;
  /** ISO yyyy-MM-dd. */
  data: string;
};

/** Resumo do mês devolvido pela análise e pelo detalhe (D-26). */
export type ResumoAnalitico = {
  totalRecebido: number;
  totalPago: number;
  totalComprometido: number;
  saldoPrevisto: number;
  /** Nulo quando o lote não tem fatura de cartão. */
  totalFatura: number | null;
  /** ISO yyyy-MM-dd — nulo sem fatura. */
  dataVencimento: string | null;
  alertas: AlertaImportacao[];
  gastosAtipicos: GastoAtipicoImportacao[];
};

/**
 * Item de staging devolvido para a tela de revisão (contrato do 05-04).
 * `valor` é número JSON: a API serializa BigDecimal plain
 * (write-bigdecimal-as-plain, scale 2 preservado no texto do JSON).
 */
export type ImportacaoItemRevisao = {
  id: number;
  /** ISO yyyy-MM-dd. */
  data: string | null;
  descricao: string | null;
  valor: number;
  /** RECEITA | DESPESA_PAGA | A_PAGAR */
  tipo: string;
  categoriaNome: string | null;
  categoriaId: number | null;
  /** CARTAO | EXTRATO */
  origem: string;
  parcelaAtual: number | null;
  parcelaTotal: number | null;
  /** Marcações do item (ex.: "REVISAR_CATEGORIA: …"), concatenadas. */
  alerta: string | null;
};

/** Um documento do lote (fatura/extrato) com o resultado da análise. */
export type ImportacaoDocumentoAnalise = {
  nomeArquivo: string;
  /** ANALISADO | DUPLICADO | SEM_TEXTO | ERRO */
  status: string;
  mensagem: string | null;
  documentoId: number | null;
  /** CARTAO | EXTRATO — nulo nos estados de erro. */
  tipoDocumento: string | null;
  modeloUsado: string | null;
  degradado: boolean | null;
  itens: ImportacaoItemRevisao[];
  rejeitados: Array<{ motivo: string; conteudoBruto: string | null }>;
};

/** Shape de `POST /api/importacoes/pdf` (contrato do 05-04). */
export type ImportacaoAnaliseResponse = {
  documentos: ImportacaoDocumentoAnalise[];
  resumo: ResumoAnalitico;
};

/** Item da seleção do usuário (body do confirmar — contrato do 05-05). */
export type ConfirmarItemRequest = {
  itemId: number;
  incluir: boolean;
  categoriaIdOverride?: number | null;
};

/** Body do `POST /api/importacoes/{id}/confirmar`. */
export type ConfirmarRequest = {
  itens: ConfirmarItemRequest[];
};

/** Shape de `POST /api/importacoes/{id}/confirmar` (contrato do 05-05). */
export type ConfirmarResponse = {
  importados: number;
  ignorados: number;
  duplicados: number;
  lancamentoIds: number[];
  contaAPagarIds: number[];
};

/** Linha do histórico de importações (Spring Page de DocumentoResumo). */
export type ImportacaoHistoricoResumo = {
  id: number;
  nomeArquivo: string;
  /** CARTAO | EXTRATO */
  tipoDocumento: string;
  /** ANALISADO | CONFIRMADO | DESCARTADO | DUPLICADO | SEM_TEXTO | ERRO */
  status: string;
  tamanhoBytes: number;
  /** ISO-8601. */
  criadoEm: string;
};

/** Shape paginado devolvido por `GET /api/importacoes` (Spring Page). */
export type ImportacaoHistorico = {
  content: ImportacaoHistoricoResumo[];
  totalElements: number;
};

/** Cabeçalho de fatura devolvido no detalhe de uma importação. */
export type ImportacaoFaturaView = {
  total: number;
  /** ISO yyyy-MM-dd. */
  dataVencimento: string;
  /** ISO yyyy-MM-dd (1º dia do mês de referência). */
  mesReferencia: string;
};

/** Shape de `GET /api/importacoes/{id}` (contrato do 05-04). */
export type ImportacaoDetalhe = {
  id: number;
  nomeArquivo: string;
  tipoDocumento: string;
  status: string;
  criadoEm: string;
  itens: ImportacaoItemRevisao[];
  fatura: ImportacaoFaturaView | null;
  resumo: ResumoAnalitico;
};

/**
 * Server-side: histórico de importações do tenant (GET /api/importacoes?pagina=&tamanho=).
 * Segue o padrão de `getMe()`: null só com sessão inválida; outra falha lança.
 */
export async function getImportacoes(
  pagina: number,
  tamanho: number,
): Promise<ImportacaoHistorico | null> {
  const historico = await buscarNaApi<ImportacaoHistorico>(
    `/api/importacoes?pagina=${pagina}&tamanho=${tamanho}`,
    await tokenDaSessao(),
  );
  return historico && { content: historico.content, totalElements: historico.totalElements };
}
