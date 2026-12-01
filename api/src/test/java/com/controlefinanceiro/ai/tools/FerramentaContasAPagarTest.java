package com.controlefinanceiro.ai.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.common.Relogio;
import com.controlefinanceiro.conta.ContaAPagarResponse;
import com.controlefinanceiro.conta.ContaAPagarService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class FerramentaContasAPagarTest {

  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private static final ContextoFerramenta TENANT = new ContextoFerramenta(1L, 7L);

  /** 23h de 30/11 em São Paulo (02h de 01/12 em UTC): "hoje" é 30/11. */
  private static final LocalDate HOJE = LocalDate.of(2026, 11, 30);

  private ContaAPagarService service;
  private FerramentaContasAPagar ferramenta;

  @BeforeEach
  void preparar() {
    service = mock(ContaAPagarService.class);
    ferramenta =
        new FerramentaContasAPagar(service, Relogio.fixo(Instant.parse("2026-12-01T02:00:00Z")));
  }

  private static ContaAPagarResponse conta(
      long id, String descricao, String valor, LocalDate vencimento, String status) {
    return new ContaAPagarResponse(
        id,
        descricao,
        new BigDecimal(valor),
        vencimento,
        status,
        3L,
        "Moradia",
        "PAGO".equals(status),
        null,
        null,
        null,
        null,
        "MANUAL");
  }

  private static ObjectNode args() {
    return MAPPER.createObjectNode();
  }

  private JsonNode executar(ObjectNode args) {
    return MAPPER.readTree(ferramenta.listar(args, TENANT).conteudo());
  }

  @Test
  @DisplayName(
      "padrão EM_ABERTO: só não pagas, totais vencido e a vencer em 7 dias, tenant do contexto")
  void padraoEmAberto() {
    when(service.listar(eq(1L), eq(7L), eq(Boolean.FALSE), isNull(), isNull()))
        .thenReturn(
            List.of(
                conta(1, "Luz", "180.50", HOJE.minusDays(2), "VENCIDO"),
                conta(2, "Aluguel", "1500.00", HOJE, "PENDENTE"),
                conta(3, "Internet", "99.90", HOJE.plusDays(7), "PENDENTE"),
                conta(4, "IPTU", "400.00", HOJE.plusDays(8), "PENDENTE")));

    JsonNode r = executar(args());

    assertThat(r.path("hoje").asString()).isEqualTo("2026-11-30");
    assertThat(r.path("status").asString()).isEqualTo("EM_ABERTO");
    assertThat(r.path("quantidade").asInt()).isEqualTo(4);
    assertThat(r.path("total").asString()).isEqualTo("2180.40");
    assertThat(r.path("total_vencido").asString()).isEqualTo("180.50");
    // Hoje e hoje+7 entram; hoje+8 não.
    assertThat(r.path("total_a_vencer_7_dias").asString()).isEqualTo("1599.90");
    assertThat(r.path("contas")).hasSize(4);
    // Próximas a vencer primeiro; a vencida vai para o fim.
    assertThat(r.path("contas").get(0).path("descricao").asString()).isEqualTo("Aluguel");
    assertThat(r.path("contas").get(3).path("descricao").asString()).isEqualTo("Luz");
    assertThat(r.path("contas").get(0).path("categoria").asString()).isEqualTo("Moradia");
    assertThat(r.path("lista_cortada").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("status VENCIDO filtra; datas do período vão para a consulta")
  void filtroDeStatusEPeriodo() {
    when(service.listar(
            eq(1L),
            eq(7L),
            eq(Boolean.FALSE),
            eq(LocalDate.of(2026, 11, 1)),
            eq(LocalDate.of(2026, 11, 30))))
        .thenReturn(
            List.of(
                conta(1, "Luz", "180.50", HOJE.minusDays(2), "VENCIDO"),
                conta(2, "Aluguel", "1500.00", HOJE, "PENDENTE")));
    ObjectNode args = args();
    args.put("status", "vencido");
    args.put("vencimentoDe", "2026-11-01");
    args.put("vencimentoAte", "2026-11-30");

    JsonNode r = executar(args);

    assertThat(r.path("quantidade").asInt()).isEqualTo(1);
    assertThat(r.path("total").asString()).isEqualTo("180.50");
    assertThat(r.path("contas").get(0).path("status").asString()).isEqualTo("VENCIDO");
  }

  @Test
  @DisplayName("PAGO consulta só as pagas e não traz os totais de vencido/a vencer")
  void pagas() {
    when(service.listar(eq(1L), eq(7L), eq(Boolean.TRUE), any(), any()))
        .thenReturn(List.of(conta(1, "Luz", "180.50", HOJE.minusDays(2), "PAGO")));
    ObjectNode args = args();
    args.put("status", "PAGO");

    JsonNode r = executar(args);

    assertThat(r.path("total").asString()).isEqualTo("180.50");
    assertThat(r.has("total_vencido")).isFalse();
  }

  @Test
  @DisplayName("no máximo 10 contas na lista; a quantidade e o total contam todas")
  void maximoDezContas() {
    List<ContaAPagarResponse> contas = new ArrayList<>();
    for (int i = 0; i < 12; i++) {
      contas.add(conta(i, "Conta " + i, "10.00", HOJE.plusDays(i), "PENDENTE"));
    }
    when(service.listar(any(), any(), any(), any(), any())).thenReturn(contas);

    JsonNode r = executar(args());

    assertThat(r.path("contas")).hasSize(10);
    assertThat(r.path("quantidade").asInt()).isEqualTo(12);
    assertThat(r.path("total").asString()).isEqualTo("120.00");
    assertThat(r.path("lista_cortada").asBoolean()).isTrue();
  }

  @Test
  @DisplayName("com 12 vencidas, a próxima a vencer ainda entra no corte de 10")
  void proximaEntraMesmoComMuitasVencidas() {
    List<ContaAPagarResponse> contas = new ArrayList<>();
    for (int i = 12; i > 0; i--) {
      contas.add(conta(i, "Vencida " + i, "10.00", HOJE.minusDays(i), "VENCIDO"));
    }
    contas.add(conta(99, "Aluguel", "1500.00", HOJE.plusDays(2), "PENDENTE"));
    when(service.listar(any(), any(), any(), any(), any())).thenReturn(contas);

    JsonNode r = executar(args());

    assertThat(r.path("contas")).hasSize(10);
    assertThat(r.path("contas").get(0).path("descricao").asString()).isEqualTo("Aluguel");
    assertThat(r.path("total_vencido").asString()).isEqualTo("120.00");
  }

  @Test
  @DisplayName("descrição longa é cortada em 80 caracteres sem quebrar emoji")
  void descricaoCortada() {
    String longa = "😀".repeat(100);
    when(service.listar(any(), any(), any(), any(), any()))
        .thenReturn(List.of(conta(1, longa, "10.00", HOJE, "PENDENTE")));

    String descricao = executar(args()).path("contas").get(0).path("descricao").asString();

    assertThat(descricao.codePointCount(0, descricao.length())).isEqualTo(80);
    assertThat(descricao).isEqualTo("😀".repeat(80));
  }

  @Test
  @DisplayName("argumentos inválidos devolvem erro sem consultar o banco")
  void argumentosInvalidos() {
    ObjectNode status = args();
    status.put("status", "QUALQUER");
    ObjectNode data = args();
    data.put("vencimentoDe", "30/11/2026");
    ObjectNode invertido = args();
    invertido.put("vencimentoDe", "2026-12-01");
    invertido.put("vencimentoAte", "2026-11-01");

    assertThat(executar(status).has("erro")).isTrue();
    assertThat(executar(data).has("erro")).isTrue();
    assertThat(executar(invertido).has("erro")).isTrue();
    verifyNoInteractions(service);
  }

  @Test
  @DisplayName("tenant vem do contexto: nunca de argumentos")
  void tenantDoContexto() {
    when(service.listar(any(), any(), any(), any(), any())).thenReturn(List.of());
    ObjectNode args = args();
    args.put("empresaId", 999);
    args.put("usuarioId", 888);

    executar(args);

    verify(service).listar(eq(1L), eq(7L), eq(Boolean.FALSE), isNull(), isNull());
  }
}
