import {
  chatComIA,
  gravarLancamentos,
  type AiChatRequest,
  type AiChatResponse,
  type AiPropostaLancamento,
} from "@/lib/api-client";
import type {
  ChatResponse,
  ConfirmarLancamentoRequest,
  PropostaLancamento,
} from "./types";
import { normalizarValorParaApi } from "@/lib/money";

function valorParaApi(valor: string | number): string {
  const normalizado = normalizarValorParaApi(String(valor));
  if (!normalizado) {
    throw new Error("Informe um valor maior que zero.");
  }
  return normalizado;
}

/**
 * Envia uma mensagem para o serviço de IA via API real (POST /api/ai/chat).
 */
export async function enviarMensagem(
  req: AiChatRequest,
): Promise<ChatResponse> {
  try {
    const resposta = await chatComIA({
      mensagem: req.mensagem,
      // A API aceita apenas {role, content} no histórico (fail-on-unknown-properties):
      // enviar o ChatMessage inteiro (id, criadoEm, lancamentoProposta...) é rejeitado com 400.
      historico: req.historico.map((m) => ({
        role: m.role,
        content: m.content,
      })),
      sessionId: req.sessionId,
    });

    if (!resposta) {
      return {
        intent: "esclarecimento",
        resposta:
          "Não foi possível conectar ao serviço de IA. Tente novamente mais tarde.",
        opcoes: ["Tentar novamente", "Falar com atendente"],
      };
    }

    return mapearResposta(resposta);
  } catch (erro) {
    return {
      intent: "esclarecimento",
      resposta:
        erro instanceof Error && erro.message
          ? erro.message
          : "Não foi possível conectar ao serviço de IA. Tente novamente mais tarde.",
      opcoes: ["Tentar novamente", "Falar com atendente"],
    };
  }
}

/**
 * Mapeia a resposta da API (AiChatResponse) para o formato esperado pelo
 * frontend (ChatResponse).
 */
function mapearResposta(resposta: AiChatResponse): ChatResponse {
  switch (resposta.intent) {
    case "lancamento": {
      const proposta = resposta.proposta;
      if (!proposta) {
        return {
          intent: "esclarecimento",
          resposta: "Não foi possível entender o lançamento. Tente novamente.",
          opcoes: ["Tentar novamente"],
        };
      }
      const mapear = (p: AiPropostaLancamento): PropostaLancamento => ({
        tipo: p.tipo,
        valor: p.valor,
        data: p.data,
        categoriaId: p.categoriaId,
        categoriaSugerida: p.categoriaSugerida,
        descricao: p.descricao,
      });
      const lista = resposta.propostas?.length ? resposta.propostas : [proposta];
      return {
        intent: "lancamento",
        resposta: resposta.resposta,
        proposta: mapear(proposta),
        propostas: lista.map(mapear),
      };
    }
    case "conta_a_pagar": {
      const contas = (resposta.contasPropostas ?? []).filter(
        (c) =>
          c &&
          typeof c.descricao === "string" &&
          c.descricao.trim() !== "" &&
          Number(c.valor) > 0 &&
          /^\d{4}-\d{2}-\d{2}$/.test(c.vencimento),
      );
      if (contas.length === 0) {
        return {
          intent: "esclarecimento",
          resposta: "Não consegui entender a conta. Informe a descrição, o valor e o vencimento.",
          opcoes: ["Tentar novamente"],
        };
      }
      return {
        intent: "conta_a_pagar",
        resposta: resposta.resposta,
        contasPropostas: contas.map((c) => ({
          descricao: c.descricao.trim(),
          valor: Number(c.valor),
          vencimento: c.vencimento,
          categoriaSugerida: c.categoriaSugerida ?? null,
        })),
        citacoes: resposta.citacoes,
      };
    }
    case "consulta": {
      return {
        intent: "consulta",
        resposta: resposta.resposta,
        dados:
          resposta.dados?.map((d) => ({
            label: d.label,
            valor: d.valor,
          })) ?? [],
        citacoes: resposta.citacoes,
      };
    }
    case "esclarecimento":
    default:
      return {
        intent: "esclarecimento",
        resposta: resposta.resposta,
        opcoes: resposta.opcoes,
        citacoes: resposta.citacoes,
      };
  }
}

/**
 * Cria UMA conta a pagar proposta pela IA (POST /api/contas-a-pagar via BFF). O tenant vem do
 * token; a categoria é a escolhida pelo usuário no card (SAÍDA). Devolve o id criado.
 */
export async function criarContaAPagar(conta: {
  descricao: string;
  valor: number;
  vencimento: string;
  categoriaId: number;
}): Promise<number> {
  const res = await fetch("/api/contas-a-pagar", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      descricao: conta.descricao.trim(),
      valor: valorParaApi(conta.valor),
      vencimento: conta.vencimento,
      categoriaId: conta.categoriaId,
      parcelaAtual: null,
      parcelaTotal: null,
    }),
  });
  if (!res.ok) {
    let mensagem = "Não foi possível criar a conta a pagar.";
    try {
      const dados = (await res.json()) as { detail?: string; erro?: string };
      mensagem = dados.detail ?? dados.erro ?? mensagem;
    } catch {
      // mantém a mensagem padrão
    }
    throw new Error(mensagem);
  }
  const criada = (await res.json()) as { id?: number };
  return Number(criada.id ?? 0);
}

/**
 * Confirma o(s) lançamento(s) proposto(s) pela IA.
 *
 * A gravação é feita pelo endpoint de LOTE da API (POST /api/lancamentos/lote): transação
 * tudo-ou-nada (LOT-01/LOT-02) e tenant exclusivamente do token (R3).
 */
export async function confirmarLancamento(
  req: ConfirmarLancamentoRequest,
): Promise<{ id: string }> {
  const categoriaId = Number(req.categoriaId);
  if (!categoriaId) {
    throw new Error("Escolha a categoria do lançamento antes de confirmar.");
  }

  const ids = await gravarLancamentos([
    {
      categoriaId,
      tipo: req.tipo,
      valor: valorParaApi(req.valor),
      data: req.data,
      descricao: req.descricao,
    },
  ]);

  if (!ids) {
    throw new Error("Não foi possível registrar o lançamento.");
  }

  return { id: String(ids[0] ?? `confirm-${Date.now()}`) };
}

/**
 * Confirma vários lançamentos de uma vez (mensagem com vários itens). Uma única transação:
 * ou entra tudo, ou nada é gravado.
 */
export async function confirmarLancamentos(
  reqs: ConfirmarLancamentoRequest[],
): Promise<number[]> {
  const linhas = reqs.map((req) => {
    const categoriaId = Number(req.categoriaId);
    if (!categoriaId) {
      throw new Error("Escolha a categoria de todos os lançamentos antes de confirmar.");
    }
    return {
      categoriaId,
      tipo: req.tipo,
      valor: valorParaApi(req.valor),
      data: req.data,
      descricao: req.descricao,
    };
  });

  const ids = await gravarLancamentos(linhas);
  if (!ids) {
    throw new Error("Não foi possível registrar os lançamentos.");
  }
  return ids;
}
