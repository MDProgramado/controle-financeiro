package com.controlefinanceiro.dashboard;

import com.controlefinanceiro.common.UsuarioContext;
import com.controlefinanceiro.common.ValidacaoException;
import com.controlefinanceiro.dashboard.dto.CategoryExpense;
import com.controlefinanceiro.dashboard.dto.DashboardResponse;
import com.controlefinanceiro.dashboard.dto.SerieMensal;
import com.controlefinanceiro.dashboard.dto.TotalMensal;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Agregação financeira sempre escalonada por empresa_id e usuario_id do token. */
@Service
public class DashboardService {

  private static final BigDecimal CEM = new BigDecimal("100");
  private static final BigDecimal ZERO = new BigDecimal("0.00");
  private static final int MAXIMO_MESES_SERIE = 24;

  private final DashboardRepository dashboardRepository;

  public DashboardService(DashboardRepository dashboardRepository) {
    this.dashboardRepository = dashboardRepository;
  }

  /** Sobrecarga usada por fluxos internos que já possuem apenas o tenant explícito. */
  @Transactional(readOnly = true)
  public DashboardResponse obterDashboard(Long empresaId, Integer ano, Integer mes) {
    return obterDashboard(empresaId, UsuarioContext.getUsuarioId(), ano, mes);
  }

  @Transactional(readOnly = true)
  public DashboardResponse obterDashboard(
      Long empresaId, Long usuarioId, Integer ano, Integer mes) {
    validarAnoMes(ano, mes);
    LocalDate dataInicio = LocalDate.of(ano, mes, 1);
    LocalDate dataFim = dataInicio.withDayOfMonth(dataInicio.lengthOfMonth());

    BigDecimal totalEntradas =
        dashboardRepository.totalEntradas(empresaId, usuarioId, dataInicio, dataFim);
    BigDecimal totalSaidas =
        dashboardRepository.totalSaidas(empresaId, usuarioId, dataInicio, dataFim);
    BigDecimal saldo = totalEntradas.subtract(totalSaidas);

    List<CategoryExpense> categorias =
        dashboardRepository.breakdownSaida(empresaId, usuarioId, dataInicio, dataFim);

    LocalDate mesAnteriorInicio = dataInicio.minusMonths(1);
    LocalDate mesAnteriorFim = mesAnteriorInicio.withDayOfMonth(mesAnteriorInicio.lengthOfMonth());

    BigDecimal totalEntradasAnt =
        dashboardRepository.totalEntradas(empresaId, usuarioId, mesAnteriorInicio, mesAnteriorFim);
    BigDecimal totalSaidasAnt =
        dashboardRepository.totalSaidas(empresaId, usuarioId, mesAnteriorInicio, mesAnteriorFim);
    BigDecimal saldoAnt = totalEntradasAnt.subtract(totalSaidasAnt);

    BigDecimal variacaoEntradas = totalEntradas.subtract(totalEntradasAnt);
    BigDecimal variacaoSaidas = totalSaidas.subtract(totalSaidasAnt);
    BigDecimal variacaoSaldo = saldo.subtract(saldoAnt);

    return new DashboardResponse(
        totalEntradas,
        totalSaidas,
        saldo,
        variacaoEntradas,
        variacaoSaidas,
        variacaoSaldo,
        calcularPercentual(totalEntradas, totalEntradasAnt),
        calcularPercentual(totalSaidas, totalSaidasAnt),
        calcularPercentual(saldo, saldoAnt),
        categorias);
  }

  /** Totais de {@code meses} meses seguidos, do mais antigo até ano/mês; mês sem dados vem zero. */
  @Transactional(readOnly = true)
  public List<SerieMensal> obterSerie(
      Long empresaId, Long usuarioId, Integer ano, Integer mes, Integer meses) {
    validarAnoMes(ano, mes);
    if (meses == null || meses < 1 || meses > MAXIMO_MESES_SERIE) {
      throw new ValidacaoException("meses deve estar entre 1 e " + MAXIMO_MESES_SERIE);
    }
    YearMonth ultimo = YearMonth.of(ano, mes);
    YearMonth primeiro = ultimo.minusMonths(meses - 1L);

    Map<YearMonth, BigDecimal> entradas = new HashMap<>();
    Map<YearMonth, BigDecimal> saidas = new HashMap<>();
    for (TotalMensal total :
        dashboardRepository.totaisPorMes(
            empresaId, usuarioId, primeiro.atDay(1), ultimo.atEndOfMonth())) {
      ("ENTRADA".equals(total.tipo()) ? entradas : saidas)
          .put(YearMonth.of(total.ano(), total.mes()), total.total());
    }

    List<SerieMensal> serie = new ArrayList<>(meses);
    for (YearMonth m = primeiro; !m.isAfter(ultimo); m = m.plusMonths(1)) {
      serie.add(
          new SerieMensal(
              m.getYear(),
              m.getMonthValue(),
              entradas.getOrDefault(m, ZERO),
              saidas.getOrDefault(m, ZERO)));
    }
    return serie;
  }

  private static void validarAnoMes(Integer ano, Integer mes) {
    if (ano == null || ano < 1900 || ano > 2100) {
      throw new ValidacaoException("ano deve estar entre 1900 e 2100");
    }
    if (mes == null || mes < 1 || mes > 12) {
      throw new ValidacaoException("mês deve estar entre 1 e 12");
    }
  }

  private String calcularPercentual(BigDecimal atual, BigDecimal anterior) {
    if (anterior == null || anterior.compareTo(BigDecimal.ZERO) <= 0) {
      return "—";
    }
    BigDecimal variacao = atual.subtract(anterior);
    BigDecimal percentual = variacao.multiply(CEM).divide(anterior, 2, RoundingMode.HALF_EVEN);
    return percentual.setScale(2, RoundingMode.HALF_EVEN).toPlainString();
  }
}
