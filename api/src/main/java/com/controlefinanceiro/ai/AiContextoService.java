package com.controlefinanceiro.ai;

import com.controlefinanceiro.common.Relogio;
import com.controlefinanceiro.common.UsuarioContext;
import com.controlefinanceiro.conta.ContaAPagarRepository;
import com.controlefinanceiro.dashboard.DashboardRepository;
import com.controlefinanceiro.dashboard.dto.CategoryExpense;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Monta o contexto de DADOS REAIS da empresa que é injetado no prompt da IA.
 *
 * <p>Sem isso a IA não tem como responder consultas ("quanto gastei esse mês?") sem inventar
 * números — o que quebraria a proposta central do produto (números confiáveis ao centavo).
 *
 * <p>Todos os valores vêm do banco com SUM/SQL e são formatados em pt-BR. Todo cálculo monetário
 * usa {@link BigDecimal} com scale=2 e {@link RoundingMode#HALF_EVEN} (R1). O tenant vem
 * exclusivamente do JWT (R3).
 *
 * <p>Minimização de dados (LGPD): o contexto fixo traz só totais do mês atual e do anterior e o
 * resumo por categoria (nome + total) desses dois meses. Nenhuma descrição de lançamento (texto
 * livre do usuário) e nenhum dado pessoal (nome, e-mail, telefone, CPF) entra aqui; detalhes são
 * obtidos sob demanda pela ferramenta {@code consultar_historico_e_comparativo}. Das contas a pagar
 * entram só dois agregados (vencido e a vencer em 7 dias); a lista vem da ferramenta {@code
 * listar_contas_a_pagar}.
 */
@Service
public class AiContextoService {

  /** Mês atual + mês anterior. */
  private static final int MESES_NO_HISTORICO = 2;

  /** Janela de "a vencer" do contexto fixo. */
  private static final int DIAS_A_VENCER = 7;

  private final DashboardRepository dashboardRepository;
  private final ContaAPagarRepository contaAPagarRepository;
  private final Relogio relogio;

  /** Sem contas a pagar no contexto (testes que só olham lançamentos). */
  public AiContextoService(DashboardRepository dashboardRepository) {
    this(dashboardRepository, null, new Relogio());
  }

  @Autowired
  public AiContextoService(
      DashboardRepository dashboardRepository,
      ContaAPagarRepository contaAPagarRepository,
      Relogio relogio) {
    this.dashboardRepository = dashboardRepository;
    this.contaAPagarRepository = contaAPagarRepository;
    this.relogio = relogio;
  }

  /**
   * Gera o texto de contexto com os números reais da empresa.
   *
   * @param empresaId tenant extraído do token (R3)
   * @return texto pronto para o prompt
   */
  public String montarContexto(Long empresaId) {
    return montarContexto(empresaId, UsuarioContext.getUsuarioId());
  }

  @Transactional(readOnly = true)
  public String montarContexto(Long empresaId, Long usuarioId) {
    if (empresaId == null) {
      return "";
    }

    LocalDate hoje = relogio.hoje();
    StringBuilder sb = new StringBuilder();

    sb.append("Totais por mês (entradas / saídas / saldo):\n");
    for (int i = 0; i < MESES_NO_HISTORICO; i++) {
      LocalDate inicio = hoje.withDayOfMonth(1).minusMonths(i);
      LocalDate fim = inicio.withDayOfMonth(inicio.lengthOfMonth());
      BigDecimal entradas =
          normalizar(dashboardRepository.totalEntradas(empresaId, usuarioId, inicio, fim));
      BigDecimal saidas =
          normalizar(dashboardRepository.totalSaidas(empresaId, usuarioId, inicio, fim));
      BigDecimal saldo = entradas.subtract(saidas);
      sb.append("- ")
          .append(nomeMes(inicio))
          .append(" de ")
          .append(inicio.getYear())
          .append(": entradas ")
          .append(formatarMoeda(entradas))
          .append(" | saídas ")
          .append(formatarMoeda(saidas))
          .append(" | saldo ")
          .append(formatarMoeda(saldo))
          .append("\n");
    }

    LocalDate inicioMes = hoje.withDayOfMonth(1);
    sb.append("\nCategorias no mês atual (").append(nomeMes(inicioMes)).append("):\n");
    categorias(sb, empresaId, usuarioId, inicioMes);

    // Mês anterior também por categoria ("quanto gastei com lazer no mês passado?"): só nome da
    // categoria e total, como no mês atual.
    LocalDate inicioAnterior = inicioMes.minusMonths(1);
    sb.append("\nCategorias no mês anterior (")
        .append(nomeMes(inicioAnterior))
        .append(" de ")
        .append(inicioAnterior.getYear())
        .append("):\n");
    categorias(sb, empresaId, usuarioId, inicioAnterior);

    contasAPagar(sb, empresaId, usuarioId, hoje);

    return sb.toString();
  }

  /** Só os dois agregados das contas em aberto; detalhes pela ferramenta listar_contas_a_pagar. */
  private void contasAPagar(StringBuilder sb, Long empresaId, Long usuarioId, LocalDate hoje) {
    if (contaAPagarRepository == null || usuarioId == null) {
      return;
    }
    BigDecimal vencido =
        contaAPagarRepository.somaEmAbertoAte(empresaId, usuarioId, hoje.minusDays(1));
    BigDecimal aVencer =
        contaAPagarRepository.somaEmAbertoEntre(
            empresaId, usuarioId, hoje, hoje.plusDays(DIAS_A_VENCER));
    sb.append("\nContas a pagar em aberto:\n")
        .append("- vencido: ")
        .append(formatarMoeda(vencido))
        .append("\n- a vencer nos próximos ")
        .append(DIAS_A_VENCER)
        .append(" dias: ")
        .append(formatarMoeda(aVencer))
        .append("\n");
  }

  /** Totais por categoria (saídas e entradas) do mês que começa em {@code inicio}. */
  private void categorias(StringBuilder sb, Long empresaId, Long usuarioId, LocalDate inicio) {
    LocalDate fim = inicio.withDayOfMonth(inicio.lengthOfMonth());
    List<CategoryExpense> saidasPorCategoria =
        dashboardRepository.breakdownSaida(empresaId, usuarioId, inicio, fim);
    List<CategoryExpense> entradasPorCategoria =
        dashboardRepository.breakdownEntrada(empresaId, usuarioId, inicio, fim);
    for (CategoryExpense c : saidasPorCategoria) {
      if (c.total() != null && c.total().signum() > 0) {
        sb.append("- SAIDA ")
            .append(formatarMoeda(c.total()))
            .append(" em ")
            .append(c.nome())
            .append("\n");
      }
    }
    for (CategoryExpense c : entradasPorCategoria) {
      if (c.total() != null && c.total().signum() > 0) {
        sb.append("- ENTRADA ")
            .append(formatarMoeda(c.total()))
            .append(" em ")
            .append(c.nome())
            .append("\n");
      }
    }
  }

  private String nomeMes(LocalDate data) {
    return data.getMonth().getDisplayName(TextStyle.FULL, Locale.forLanguageTag("pt-BR"));
  }

  private BigDecimal normalizar(BigDecimal valor) {
    if (valor == null) {
      return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_EVEN);
    }
    return valor.setScale(2, RoundingMode.HALF_EVEN);
  }

  private String formatarMoeda(BigDecimal valor) {
    java.text.DecimalFormat formato =
        new java.text.DecimalFormat(
            "#,##0.00", java.text.DecimalFormatSymbols.getInstance(Locale.forLanguageTag("pt-BR")));
    return "R$ " + formato.format(normalizar(valor));
  }
}
