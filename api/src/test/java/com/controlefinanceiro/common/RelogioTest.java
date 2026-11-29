package com.controlefinanceiro.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RelogioTest {

  @Test
  @DisplayName("22h de São Paulo (01h UTC do dia seguinte) ainda é hoje em São Paulo")
  void dataDeSaoPaulo() {
    // 2026-11-29T22:00-03:00 = 2026-11-30T01:00Z
    Relogio relogio = Relogio.fixo(Instant.parse("2026-11-30T01:00:00Z"));

    assertThat(relogio.hoje()).isEqualTo(LocalDate.of(2026, 11, 29));
    assertThat(relogio.agora().getOffset().getTotalSeconds()).isEqualTo(-3 * 3600);
  }
}
