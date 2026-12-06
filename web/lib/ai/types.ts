/**
 * Contrato do módulo de IA (fase frontend — Prompt 5).
 *
 * Estes tipos definem a interface entre o frontend e o backend de IA
 * (OpenRouter). O backend ainda não existe: este arquivo é o contrato que
 * será implementado posteriormente.
 */

export type Intent = "consulta" | "lancamento" | "esclarecimento" | "conta_a_pagar";

export type ChatMessage = {
  id: string;
  role: "user" | "assistant";
  content: string;
  criadoEm: Date;
  /** Preenchido apenas quando role === "assistant" e intent === "lancamento" */
  lancamentoProposta?: PropostaLancamento;
  /**
   * Preenchido quando role === "assistant" e intent === "lancamento".
   * Uma mensagem pode conter VÁRIOS lançamentos (ex.: "salário 2400, aluguel 900, luz 100...").
   */
  lancamentoPropostas?: PropostaLancamento[];
  /** Preenchido apenas quando role === "assistant" e intent === "consulta" */
  consultaDados?: ConsultaResultado[];
  /** Preenchido apenas quando role === "assistant" e intent === "esclarecimento" */
  opcoes?: string[];
  citacoes?: Citacao[];
  /** Preenchido apenas quando role === "assistant" e intent === "conta_a_pagar" */
  contasPropostas?: PropostaContaAPagar[];
};

export type ChatRequest = {
  mensagem: string;
  historico: ChatMessage[];
};

export type ConsultaResultado = {
  label: string;
  valor: number;
};

export type Citacao = {
  sourceId: string;
  titulo: string | null;
  organizacao: string | null;
  vigencia: string | null;
  dispositivo: string | null;
};

export type PropostaLancamento = {
  tipo: "ENTRADA" | "SAIDA";
  valor: number; // em reais, sempre > 0
  data: string; // ISO yyyy-mm-dd
  categoriaId: string | null; // null = IA não tem certeza, usuário escolhe
  categoriaSugerida?: string;
  descricao?: string;
};

/** Proposta confirmada: o valor já vai como decimal em texto ("1234.56"). */
export type ConfirmarLancamentoRequest = Omit<PropostaLancamento, "valor"> & { valor: string };

/** Conta a pagar proposta pela IA (nunca gravada sem o usuário confirmar). */
export type PropostaContaAPagar = {
  descricao: string;
  valor: number; // em reais, sempre > 0
  vencimento: string; // ISO yyyy-mm-dd
  categoriaSugerida?: string | null;
};

export type ChatResponse =
  | {
      intent: "consulta";
      resposta: string;
      dados?: ConsultaResultado[];
      citacoes?: Citacao[];
    }
  | {
      intent: "lancamento";
      resposta: string;
      /** Primeiro lançamento (compatibilidade com o fluxo de lançamento único). */
      proposta: PropostaLancamento;
      /** Todos os lançamentos da mensagem (pode ter mais de um). */
      propostas?: PropostaLancamento[];
      citacoes?: Citacao[];
    }
  | {
      intent: "esclarecimento";
      resposta: string;
      opcoes?: string[];
      citacoes?: Citacao[];
    }
  | {
      intent: "conta_a_pagar";
      resposta: string;
      contasPropostas: PropostaContaAPagar[];
      citacoes?: Citacao[];
    };
