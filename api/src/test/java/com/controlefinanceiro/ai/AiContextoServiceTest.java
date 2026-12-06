package com.controlefinanceiro.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.common.UsuarioAuth;
import com.controlefinanceiro.common.UsuarioAuthAuthenticationToken;
import com.controlefinanceiro.dashboard.DashboardRepository;
import com.controlefinanceiro.dashboard.dto.CategoryExpense;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** Item 1.4: minimização dos dados enviados ao LLM. */
class AiContextoServiceTest {

  private static final String EMAIL = "maria.cliente@exemplo.com.br";
  private static final String TELEFONE = "+5511988887777";

  @AfterEach
  void limpar() {
    SecurityContextHolder.clearContext();
  }

  private static AiContextoService contextoService(DashboardRepository dashboard) {
    return new AiContextoService(
        dashboard,
        mock(com.controlefinanceiro.conta.ContaAPagarRepository.class),
        new com.controlefinanceiro.common.Relogio());
  }

  private DashboardRepository dashboard() {
    DashboardRepository dashboard = mock(DashboardRepository.class);
    when(dashboard.totalEntradas(anyLong(), anyLong(), any(), any()))
        .thenReturn(new BigDecimal("5000.00"));
    when(dashboard.totalSaidas(anyLong(), anyLong(), any(), any()))
        .thenReturn(new BigDecimal("1200.50"));
    when(dashboard.breakdownSaida(anyLong(), anyLong(), any(), any()))
        .thenReturn(List.of(new CategoryExpense(1L, "Mercado", new BigDecimal("700.00"))));
    when(dashboard.breakdownEntrada(anyLong(), anyLong(), any(), any()))
        .thenReturn(List.of(new CategoryExpense(2L, "Salário", new BigDecimal("5000.00"))));
    return dashboard;
  }

  @Test
  @DisplayName("contas a pagar: só os agregados vencido e a vencer em 7 dias, com datas de SP")
  void contasAPagarSoAgregados() {
    com.controlefinanceiro.conta.ContaAPagarRepository contas =
        mock(com.controlefinanceiro.conta.ContaAPagarRepository.class);
    java.time.LocalDate hoje = java.time.LocalDate.of(2026, 11, 30);
    when(contas.somaEmAbertoAte(1L, 7L, hoje.minusDays(1))).thenReturn(new BigDecimal("320.00"));
    when(contas.somaEmAbertoEntre(1L, 7L, hoje, hoje.plusDays(7)))
        .thenReturn(new BigDecimal("1500.00"));
    // 23h30 de 30/11 em São Paulo já é 01/12 em UTC: o "hoje" tem de ser 30/11.
    com.controlefinanceiro.common.Relogio relogio =
        com.controlefinanceiro.common.Relogio.fixo(java.time.Instant.parse("2026-12-01T02:30:00Z"));

    String contexto = new AiContextoService(dashboard(), contas, relogio).montarContexto(1L, 7L);

    assertThat(contexto)
        .contains("Contas a pagar em aberto")
        .contains("vencido: R$ 320,00")
        .contains("a vencer nos próximos 7 dias: R$ 1.500,00");
    verify(contas).somaEmAbertoAte(1L, 7L, hoje.minusDays(1));
    verify(contas).somaEmAbertoEntre(1L, 7L, hoje, hoje.plusDays(7));
    org.mockito.Mockito.verifyNoMoreInteractions(contas);
  }

  @Test
  @DisplayName("contexto tem só totais do mês atual e anterior e categorias do mês atual")
  void contextoMinimo() {
    DashboardRepository dashboard = dashboard();

    String contexto = contextoService(dashboard).montarContexto(1L, 7L);

    verify(dashboard, times(2)).totalEntradas(eq(1L), eq(7L), any(), any());
    verify(dashboard, times(2)).totalSaidas(eq(1L), eq(7L), any(), any());
    assertThat(contexto).contains("Mercado").contains("Salário").contains("R$ 5.000,00");
    assertThat(contexto.lines().filter(l -> l.contains("entradas R$")).count()).isEqualTo(2);
    assertThat(contexto).doesNotContainIgnoringCase("últimos").doesNotContain("lançamentos:");
  }

  @Test
  @DisplayName(
      "contexto traz também o resumo por categoria do mês anterior (só nome e total), separado do"
          + " mês atual")
  void categoriasDoMesAnterior() {
    java.time.LocalDate inicioAtual =
        java.time.LocalDate.now(java.time.ZoneId.of("America/Sao_Paulo")).withDayOfMonth(1);
    java.time.LocalDate inicioAnterior = inicioAtual.minusMonths(1);
    DashboardRepository dashboard = dashboard();
    when(dashboard.breakdownSaida(eq(1L), eq(7L), eq(inicioAtual), any()))
        .thenReturn(List.of(new CategoryExpense(1L, "Mercado", new BigDecimal("700.00"))));
    when(dashboard.breakdownSaida(eq(1L), eq(7L), eq(inicioAnterior), any()))
        .thenReturn(List.of(new CategoryExpense(3L, "Lazer", new BigDecimal("700.00"))));
    when(dashboard.breakdownEntrada(eq(1L), eq(7L), eq(inicioAnterior), any()))
        .thenReturn(List.of(new CategoryExpense(2L, "Salário", new BigDecimal("5000.00"))));

    String contexto = contextoService(dashboard).montarContexto(1L, 7L);

    String nomeAnterior =
        inicioAnterior
            .getMonth()
            .getDisplayName(
                java.time.format.TextStyle.FULL, java.util.Locale.forLanguageTag("pt-BR"));
    int secaoAnterior = contexto.indexOf("Categorias no mês anterior (" + nomeAnterior);
    assertThat(secaoAnterior).as("seção do mês anterior").isPositive();
    String anterior = contexto.substring(secaoAnterior);
    assertThat(anterior)
        .contains("- SAIDA R$ 700,00 em Lazer")
        .contains("- ENTRADA R$ 5.000,00 em Salário")
        .doesNotContain("Mercado");
    assertThat(contexto.substring(0, secaoAnterior)).doesNotContain("Lazer");
  }

  @Test
  @DisplayName("prompt não contém descrições de lançamentos nem e-mail/telefone do usuário")
  void promptSemDadosPessoais() {
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsuarioAuthAuthenticationToken(
                new UsuarioAuth(EMAIL, 1L, 7L, 0, "USER"),
                List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    AiClient aiClient = TestesIa.mockAiClient();
    when(aiClient.completar(any(), anyLong())).thenReturn("CONSULTA|ok");
    AiMemoryStore memoria = new AiMemoryStore();
    AiService service =
        new AiService(aiClient, memoria, new AiKnowledgeStore(), contextoService(dashboard()));

    service.processar("s1", "1", "7", "quanto gastei esse mês?");

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<Map<String, Object>>> captor = ArgumentCaptor.forClass(List.class);
    verify(aiClient).completar(captor.capture(), anyLong());
    List<String> conteudos = new ArrayList<>();
    for (Map<String, Object> m : captor.getValue()) {
      conteudos.add(String.valueOf(m.get("content")));
    }
    String tudo = String.join("\n", conteudos);
    assertThat(tudo).contains("Mercado");
    assertThat(tudo).doesNotContain(EMAIL).doesNotContain(TELEFONE).doesNotContain("@");
    assertThat(tudo).doesNotContain("Últimos");
  }
}
