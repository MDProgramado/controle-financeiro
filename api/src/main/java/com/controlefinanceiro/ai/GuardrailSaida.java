package com.controlefinanceiro.ai;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Guardrail de saída do chat: descarta respostas que vazam instruções/delimitadores do prompt,
 * sinaliza propostas de lançamento suspeitas e remove citações sem fonte recuperada.
 */
public class GuardrailSaida {

  static final String AVISO_CONFERIR = "Confira o valor e a data antes de confirmar.";
  static final String RESPOSTA_GENERICA =
      "Não consegui gerar uma resposta segura agora. Pode reformular a pergunta?";

  private static final BigDecimal VALOR_MAXIMO = new BigDecimal("1000000.00");
  private static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");

  /**
   * Marcadores de vazamento: o canário (só existe no system prompt) e as tags de dados. Frases
   * comuns do prompt ("regras:", "formato obrigatório") NÃO entram: geravam falso positivo em
   * respostas legítimas ("As regras: pague-se primeiro...").
   */
  private static final List<String> MARCADORES_VAZAMENTO =
      List.of(
          SanitizadorPrompt.CANARIO.toLowerCase(Locale.ROOT),
          "<" + SanitizadorPrompt.TAG_DADOS,
          "</" + SanitizadorPrompt.TAG_DADOS,
          "<" + SanitizadorPrompt.TAG_CONHECIMENTO,
          "</" + SanitizadorPrompt.TAG_CONHECIMENTO,
          "<" + SanitizadorPrompt.TAG_FERRAMENTA,
          "</" + SanitizadorPrompt.TAG_FERRAMENTA);

  /**
   * Citação no formato da base: {@code [título — órgão, vigência, ...]}, numa linha só, com
   * travessão ou meia-risca. Não pega link markdown ({@code [texto — x](url)}) e consome só o
   * espaço horizontal antes, sem juntar parágrafos.
   */
  private static final Pattern CITACAO =
      Pattern.compile("[ \\t]*\\[[^\\[\\]\\n]*[—–][^\\[\\]\\n]*](?!\\()");

  /** {@code true} quando a resposta contém o canário do system prompt ou as tags de dados. */
  public boolean vazaInstrucoes(String texto) {
    if (texto == null) {
      return false;
    }
    String t = texto.toLowerCase(Locale.ROOT);
    return MARCADORES_VAZAMENTO.stream().anyMatch(t::contains);
  }

  public AiResponse respostaGenerica() {
    return new AiResponse(
        "esclarecimento",
        RESPOSTA_GENERICA,
        List.of(),
        null,
        List.of(),
        List.of("Tentar novamente", "Falar com atendente"));
  }

  /**
   * Mantém as propostas (lançamentos e contas a pagar), mas adiciona aviso quando algum valor passa
   * de R$ 1.000.000,00 ou a data (do lançamento ou o vencimento) está a mais de 1 ano no
   * passado/futuro.
   */
  public AiResponse revisarPropostas(AiResponse resposta) {
    if (resposta == null) {
      return resposta;
    }
    boolean suspeita =
        (resposta.propostas() != null
                && resposta.propostas().stream().anyMatch(p -> suspeita(p.valor(), p.data())))
            || resposta.contasPropostas().stream()
                .anyMatch(c -> suspeita(c.valor(), c.vencimento()));
    if (!suspeita || resposta.resposta().contains(AVISO_CONFERIR)) {
      return resposta;
    }
    return resposta.comResposta(resposta.resposta().stripTrailing() + " " + AVISO_CONFERIR);
  }

  /**
   * Remove do texto as citações no formato da base ({@code [título — órgão, ...]}). As fontes reais
   * vão à parte, em {@code citacoes}, e o chat as mostra recolhidas; no texto elas só poluem a
   * leitura (e, sem fonte recuperada, seriam inventadas).
   */
  public String removerCitacoesDoTexto(String texto) {
    return semCitacoes(texto);
  }

  /** Mesma limpeza, para quem não tem a instância (histórico do chat). */
  public static String semCitacoes(String texto) {
    if (texto == null) {
      return null;
    }
    Matcher citacao = CITACAO.matcher(texto);
    return citacao.find() ? citacao.replaceAll("").trim() : texto;
  }

  private boolean suspeita(BigDecimal valor, String dataIso) {
    if (valor != null && valor.compareTo(VALOR_MAXIMO) > 0) {
      return true;
    }
    try {
      LocalDate data = LocalDate.parse(dataIso);
      LocalDate hoje = LocalDate.now(FUSO);
      return data.isBefore(hoje.minusYears(1)) || data.isAfter(hoje.plusYears(1));
    } catch (DateTimeParseException | NullPointerException e) {
      return true;
    }
  }
}
