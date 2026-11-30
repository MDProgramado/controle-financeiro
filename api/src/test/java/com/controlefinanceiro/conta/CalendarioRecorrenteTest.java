package com.controlefinanceiro.conta;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CalendarioRecorrenteTest {

  @Test
  @DisplayName("dia 31 em mês curto vence no último dia; fevereiro de ano bissexto e comum")
  void ultimoDiaDoMes() {
    assertThat(CalendarioRecorrente.vencimento(LocalDate.of(2026, 4, 1), 31))
        .isEqualTo(LocalDate.of(2026, 4, 30));
    assertThat(CalendarioRecorrente.vencimento(LocalDate.of(2026, 2, 1), 31))
        .isEqualTo(LocalDate.of(2026, 2, 28));
    assertThat(CalendarioRecorrente.vencimento(LocalDate.of(2028, 2, 1), 30))
        .isEqualTo(LocalDate.of(2028, 2, 29));
    assertThat(CalendarioRecorrente.vencimento(LocalDate.of(2026, 12, 1), 10))
        .isEqualTo(LocalDate.of(2026, 12, 10));
  }

  @Test
  @DisplayName("gera quando faltam 10 dias ou menos para o vencimento (inclusive vencido)")
  void janelaDeDezDias() {
    LocalDate competencia = LocalDate.of(2026, 12, 1); // vence 15/12
    assertThat(CalendarioRecorrente.deveGerar(competencia, 15, LocalDate.of(2026, 12, 4)))
        .isFalse();
    assertThat(CalendarioRecorrente.deveGerar(competencia, 15, LocalDate.of(2026, 12, 5))).isTrue();
    assertThat(CalendarioRecorrente.deveGerar(competencia, 15, LocalDate.of(2026, 12, 20)))
        .isTrue();
  }

  @Test
  @DisplayName(
      "primeira competência: o mês atual se o vencimento ainda não passou, senão o próximo")
  void primeiraCompetencia() {
    assertThat(CalendarioRecorrente.primeiraCompetencia(20, LocalDate.of(2026, 11, 30)))
        .isEqualTo(LocalDate.of(2026, 12, 1));
    assertThat(CalendarioRecorrente.primeiraCompetencia(30, LocalDate.of(2026, 11, 30)))
        .isEqualTo(LocalDate.of(2026, 11, 1));
    assertThat(CalendarioRecorrente.primeiraCompetencia(31, LocalDate.of(2026, 11, 30)))
        .isEqualTo(LocalDate.of(2026, 11, 1)); // 31 em novembro = dia 30 (hoje)
  }
}
