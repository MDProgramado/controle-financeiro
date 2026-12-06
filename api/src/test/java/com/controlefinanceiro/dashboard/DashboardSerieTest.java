package com.controlefinanceiro.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.common.ValidacaoException;
import com.controlefinanceiro.dashboard.dto.SerieMensal;
import com.controlefinanceiro.dashboard.dto.TotalMensal;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class DashboardSerieTest {

  private static final BigDecimal ZERO = new BigDecimal("0.00");

  private final DashboardRepository repository = mock(DashboardRepository.class);
  private final DashboardService service = new DashboardService(repository);

  @Test
  @DisplayName("série atravessa o ano, do mais antigo ao pedido, com zero e uma consulta só")
  void serieOrdenadaComZeros() {
    when(repository.totaisPorMes(1L, 7L, LocalDate.of(2025, 12, 1), LocalDate.of(2026, 2, 28)))
        .thenReturn(
            List.of(
                new TotalMensal(2026, 2, "SAIDA", new BigDecimal("40.10")),
                new TotalMensal(2025, 12, "ENTRADA", new BigDecimal("3000.00")),
                new TotalMensal(2025, 12, "SAIDA", new BigDecimal("150.55"))));

    assertThat(service.obterSerie(1L, 7L, 2026, 2, 3))
        .containsExactly(
            new SerieMensal(2025, 12, new BigDecimal("3000.00"), new BigDecimal("150.55")),
            new SerieMensal(2026, 1, ZERO, ZERO),
            new SerieMensal(2026, 2, ZERO, new BigDecimal("40.10")));

    verify(repository).totaisPorMes(1L, 7L, LocalDate.of(2025, 12, 1), LocalDate.of(2026, 2, 28));
    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("meses de 1 a 24; ano e mês com a mesma validação do dashboard")
  void validacao() {
    for (Integer meses : new Integer[] {0, 25, -1, null}) {
      invalido(2026, 11, meses, "meses");
    }
    invalido(1899, 11, 6, "ano");
    invalido(2026, 13, 6, "mês");
    verifyNoInteractions(repository);

    assertThat(service.obterSerie(1L, 7L, 2026, 11, 1)).hasSize(1);
    assertThat(service.obterSerie(1L, 7L, 2026, 11, 24)).hasSize(24);
  }

  @Test
  @DisplayName("dinheiro sai como string, igual ao dashboard")
  void jsonComDinheiroComoString() {
    assertThat(
            new ObjectMapper()
                .writeValueAsString(new SerieMensal(2026, 2, new BigDecimal("1234.50"), ZERO)))
        .contains("\"ano\":2026", "\"mes\":2")
        .contains("\"totalEntradas\":\"1234.50\"", "\"totalSaidas\":\"0.00\"");
  }

  private void invalido(Integer ano, Integer mes, Integer meses, String campo) {
    assertThatThrownBy(() -> service.obterSerie(1L, 7L, ano, mes, meses))
        .isInstanceOf(ValidacaoException.class)
        .hasMessageContaining(campo);
  }
}
