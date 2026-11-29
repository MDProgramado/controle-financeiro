package com.controlefinanceiro.ai;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * Regras de apresentação comuns aos motores de IA (legado e Spring AI), para que o contrato de
 * {@link AiResponse} seja idêntico: parse de valor BR/US em BigDecimal escala 2 (R1), formatação R$
 * 1.234,56 e o resumo das propostas de lançamento.
 */
public final class RespostasIa {

  private RespostasIa() {}

  /**
   * Converte valores como "2.400,00", "R$ 1.234,56", "1,234.56" ou "50" em BigDecimal escala 2
   * (HALF_EVEN). Nulo quando não há número.
   */
  public static BigDecimal parseValor(String bruto) {
    if (bruto == null) return null;
    String s = bruto.trim();
    if (s.isEmpty()) return null;
    s = s.replace("R$", "").replace(" ", "").replace(" ", "");
    boolean temVirgula = s.indexOf(',') >= 0;
    boolean temPonto = s.indexOf('.') >= 0;
    if (temVirgula && temPonto) {
      if (s.lastIndexOf(',') > s.lastIndexOf('.')) {
        s = s.replace(".", "").replace(",", ".");
      } else {
        s = s.replace(",", "");
      }
    } else if (temVirgula) {
      String[] partes = s.split(",");
      if (partes.length == 2 && partes[1].length() <= 2) {
        s = s.replace(".", "").replace(",", ".");
      } else {
        s = s.replace(",", "");
      }
    } else if (temPonto) {
      String[] partes = s.split("\\.");
      if (!(partes.length == 2 && partes[1].length() <= 2)) {
        s = s.replace(".", "");
      }
    }
    s = s.replaceAll("[^0-9\\.-]", "");
    if (s.isEmpty() || "-".equals(s) || ".".equals(s)) return null;
    try {
      return new BigDecimal(s).setScale(2, RoundingMode.HALF_EVEN);
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /** Formata o valor no padrão brasileiro (R$ 1.234,56) a partir do BigDecimal (R1). */
  public static String formatarMoeda(BigDecimal valor) {
    java.text.DecimalFormat formato =
        new java.text.DecimalFormat(
            "#,##0.00",
            java.text.DecimalFormatSymbols.getInstance(java.util.Locale.forLanguageTag("pt-BR")));
    return "R$ " + formato.format(valor);
  }

  public static boolean contemProposta(
      List<AiResponse.AiPropostaLancamento> propostas, AiResponse.AiPropostaLancamento candidata) {
    for (AiResponse.AiPropostaLancamento p : propostas) {
      if (p.tipo().equals(candidata.tipo())
          && p.valor().compareTo(candidata.valor()) == 0
          && p.data().equals(candidata.data())
          && Objects.equals(p.categoriaSugerida(), candidata.categoriaSugerida())
          && Objects.equals(p.descricao(), candidata.descricao())) {
        return true;
      }
    }
    return false;
  }

  /** Resposta de intent "lancamento" com o resumo padrão das propostas. */
  public static AiResponse montarRespostaLancamento(
      List<AiResponse.AiPropostaLancamento> propostas) {
    AiResponse.AiPropostaLancamento primeira = propostas.get(0);
    String resumo;

    if (propostas.size() == 1) {
      resumo =
          String.format(
              "Entendi este lançamento: %s de %s em %s.%s",
              primeira.tipo().equals("ENTRADA") ? "Entrada" : "Saída",
              formatarMoeda(primeira.valor()),
              primeira.data(),
              primeira.categoriaSugerida() != null
                  ? " Categoria sugerida: " + primeira.categoriaSugerida()
                  : "");
    } else {
      StringBuilder sb = new StringBuilder();
      sb.append("Entendi ").append(propostas.size()).append(" lançamentos:");
      for (AiResponse.AiPropostaLancamento p : propostas) {
        String nome =
            p.categoriaSugerida() != null
                ? p.categoriaSugerida()
                : (p.descricao() != null ? p.descricao() : "sem categoria");
        sb.append(
            String.format(
                " %s %s (%s);",
                p.tipo().equals("ENTRADA") ? "Entrada" : "Saída", formatarMoeda(p.valor()), nome));
      }
      resumo = sb.toString();
    }

    return new AiResponse("lancamento", resumo, List.of(), primeira, propostas, List.of());
  }

  /** Esclarecimento quando o serviço de IA não respondeu (mesmo texto nos dois motores). */
  public static AiResponse indisponivel() {
    return new AiResponse(
        "esclarecimento",
        "Não foi possível falar com o serviço de IA agora. Tente novamente em instantes.",
        List.of(),
        null,
        List.of(),
        List.of("Tentar novamente", "Falar com atendente"));
  }

  /** Esclarecimento para erro inesperado (mesmo texto nos dois motores). */
  public static AiResponse erroInterno() {
    return new AiResponse(
        "esclarecimento",
        "Ocorreu um erro interno. Tente novamente em instantes.",
        List.of(),
        null,
        List.of(),
        List.of("Tentar novamente", "Falar com atendente"));
  }
}
