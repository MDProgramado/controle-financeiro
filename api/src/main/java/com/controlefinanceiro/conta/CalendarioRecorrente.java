package com.controlefinanceiro.conta;

import java.time.LocalDate;

/** Regras de calendário das contas fixas (recorrentes), puras e testáveis. */
public final class CalendarioRecorrente {

  /** A conta de uma competência é gerada quando faltam no máximo estes dias para o vencimento. */
  public static final int ANTECEDENCIA_DIAS = 10;

  private CalendarioRecorrente() {}

  /** Vencimento da competência: o dia pedido, ou o último dia do mês se ele não existir. */
  public static LocalDate vencimento(LocalDate competencia, int diaVencimento) {
    LocalDate inicio = competencia.withDayOfMonth(1);
    return inicio.withDayOfMonth(Math.min(diaVencimento, inicio.lengthOfMonth()));
  }

  /** Já é hora de gerar a conta desta competência (inclui vencimento passado: recupera atraso). */
  public static boolean deveGerar(LocalDate competencia, int diaVencimento, LocalDate hoje) {
    return !hoje.isBefore(vencimento(competencia, diaVencimento).minusDays(ANTECEDENCIA_DIAS));
  }

  /** Competência da primeira conta: este mês se o vencimento ainda não passou, senão o próximo. */
  public static LocalDate primeiraCompetencia(int diaVencimento, LocalDate hoje) {
    LocalDate esteMes = hoje.withDayOfMonth(1);
    return vencimento(esteMes, diaVencimento).isBefore(hoje) ? esteMes.plusMonths(1) : esteMes;
  }
}
