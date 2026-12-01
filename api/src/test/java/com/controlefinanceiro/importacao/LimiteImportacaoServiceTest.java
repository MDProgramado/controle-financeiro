package com.controlefinanceiro.importacao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.ai.AiUsoRepository;
import com.controlefinanceiro.common.Relogio;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LimiteImportacaoServiceTest {

  private static final class RelogioMovel extends Clock {
    private Instant agora = Instant.parse("2031-03-10T15:00:00Z");

    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return agora;
    }
  }

  private final RelogioMovel clock = new RelogioMovel();
  private AiUsoRepository uso;
  private LimiteImportacaoService limite;

  @BeforeEach
  void preparar() {
    uso = mock(AiUsoRepository.class);
    when(uso.custoDoDia(any(), any(), any(), any())).thenReturn(BigDecimal.ZERO);
    when(uso.custoGlobalDoDia(any(), any())).thenReturn(BigDecimal.ZERO);
    limite =
        new LimiteImportacaoService(
            uso, new Relogio(clock), 20, 60, new BigDecimal("0.50"), new BigDecimal("5.00"));
  }

  @Test
  @DisplayName("20 arquivos por hora por usuário; outro usuário tem o seu próprio teto")
  void tetoPorHora() {
    limite.reservar(1L, 7L, 10);
    limite.reservar(1L, 7L, 10);

    assertThatThrownBy(() -> limite.reservar(1L, 7L, 1))
        .isInstanceOf(LimiteImportacaoExcedidoException.class)
        .hasMessageContaining("pouco tempo");
    assertThatCode(() -> limite.reservar(1L, 8L, 10)).doesNotThrowAnyException();

    clock.agora = clock.agora.plus(Duration.ofHours(1)).plusSeconds(1);
    assertThatCode(() -> limite.reservar(1L, 7L, 10)).doesNotThrowAnyException();
  }

  @Test
  @DisplayName("60 arquivos em 24 h, mesmo espalhados em horas diferentes")
  void tetoPorDia() {
    for (int hora = 0; hora < 6; hora++) {
      limite.reservar(1L, 7L, 10);
      clock.agora = clock.agora.plus(Duration.ofHours(1)).plusSeconds(1);
    }

    assertThatThrownBy(() -> limite.reservar(1L, 7L, 1))
        .isInstanceOf(LimiteImportacaoExcedidoException.class)
        .hasMessageContaining("limite diário");
  }

  @Test
  @DisplayName("custo de extração do dia (São Paulo) no orçamento barra antes de ler o PDF")
  void orcamentoDiario() {
    // 15:00 UTC = 12:00 em São Paulo, dia 10.
    when(uso.custoDoDia(eq(1L), eq(7L), eq(LocalDate.of(2031, 3, 10)), eq("extracao")))
        .thenReturn(new BigDecimal("0.50"));

    assertThatThrownBy(() -> limite.reservar(1L, 7L, 1))
        .isInstanceOf(LimiteImportacaoExcedidoException.class)
        .hasMessageContaining("limite diário")
        .satisfies(
            e ->
                assertThat(((LimiteImportacaoExcedidoException) e).retryAfterSegundos())
                    .isBetween(1L, 86400L));
    assertThatCode(() -> limite.reservar(1L, 8L, 1)).doesNotThrowAnyException();
  }

  @Test
  @DisplayName("teto global de custo do dia barra todos os usuários")
  void orcamentoGlobalDiario() {
    when(uso.custoGlobalDoDia(eq(LocalDate.of(2031, 3, 10)), eq("extracao")))
        .thenReturn(new BigDecimal("5.00"));

    assertThatThrownBy(() -> limite.reservar(1L, 7L, 1))
        .isInstanceOf(LimiteImportacaoExcedidoException.class)
        .hasMessageContaining("do sistema")
        .satisfies(
            e ->
                assertThat(((LimiteImportacaoExcedidoException) e).retryAfterSegundos())
                    .isBetween(1L, 86400L));
    assertThatThrownBy(() -> limite.reservar(1L, 8L, 1))
        .isInstanceOf(LimiteImportacaoExcedidoException.class)
        .hasMessageContaining("do sistema");
  }
}
