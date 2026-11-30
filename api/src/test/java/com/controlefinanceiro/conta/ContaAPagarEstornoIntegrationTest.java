package com.controlefinanceiro.conta;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Desfazer a baixa de uma conta e excluir o lançamento que paga uma conta, pela API. */
@Testcontainers
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ContaAPagarEstornoIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  /** Fixture óbvio de teste: a senha real vive só na env var do serviço (D-04). */
  private static final String SENHA_FIXTURE = "fixture-somente-testes-it";

  private static final String OUTRO_EMAIL = "estorno-outro-fixture@controle.com";

  @Autowired private TestRestTemplate rest;
  @Autowired private ObjectMapper mapper;
  @Autowired private JdbcTemplate jdbc;

  private String token;
  private Long empresaId;
  private Long usuarioId;
  private Long categoriaId;

  @BeforeEach
  void preparar() {
    token = login();
    Map<String, Object> admin =
        jdbc.queryForMap(
            "select id, empresa_id from usuario where email = ?", "admin@controle.com");
    usuarioId = ((Number) admin.get("id")).longValue();
    empresaId = ((Number) admin.get("empresa_id")).longValue();
    categoriaId =
        jdbc.queryForObject(
            "INSERT INTO categoria (empresa_id, nome, tipo, pessoal, ativo)"
                + " VALUES (?, ?, 'SAIDA', false, true) RETURNING id",
            Long.class,
            empresaId,
            "Estorno " + System.nanoTime());
  }

  @AfterEach
  void limpar() {
    jdbc.update("DELETE FROM conta_a_pagar WHERE categoria_id = ?", categoriaId);
    jdbc.update("DELETE FROM lancamento WHERE categoria_id = ?", categoriaId);
    jdbc.update("DELETE FROM categoria WHERE id = ?", categoriaId);
    jdbc.update("DELETE FROM usuario WHERE email = ?", OUTRO_EMAIL);
  }

  @Test
  @DisplayName("desfazer baixa: exclui o lançamento gerado e a conta volta para pendente")
  void estornarDesfazABaixa() {
    Long contaId = criarConta(usuarioId);
    Long lancamentoId = pagar(contaId);

    ResponseEntity<String> estorno = post("/api/contas-a-pagar/" + contaId + "/estornar");

    assertThat(estorno.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode corpo = mapper.readTree(estorno.getBody());
    assertThat(corpo.get("pago").asBoolean()).isFalse();
    assertThat(corpo.get("status").asString()).isNotEqualTo("PAGO");
    Map<String, Object> conta =
        jdbc.queryForMap(
            "SELECT pago, pago_em, lancamento_id FROM conta_a_pagar WHERE id = ?", contaId);
    assertThat(conta.get("pago")).isEqualTo(false);
    assertThat(conta.get("pago_em")).isNull();
    assertThat(conta.get("lancamento_id")).isNull();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM lancamento WHERE id = ?", Integer.class, lancamentoId))
        .isZero();

    // E pode ser paga de novo.
    assertThat(pagar(contaId)).isNotNull();
  }

  @Test
  @DisplayName("estornar conta que não está paga: 409 com mensagem clara")
  void estornarContaPendente() {
    Long contaId = criarConta(usuarioId);

    ResponseEntity<String> estorno = post("/api/contas-a-pagar/" + contaId + "/estornar");

    assertThat(estorno.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(estorno.getBody()).contains("não está paga");
  }

  @Test
  @DisplayName("estornar conta de outro usuário: 404, nada muda")
  void estornarContaDeOutroUsuario() {
    Long outroUsuario =
        jdbc.queryForObject(
            "INSERT INTO usuario (empresa_id, email, senha_hash, nome, role, ativo)"
                + " VALUES (?, ?, 'hash-fixture', 'Outro', 'USER', true) RETURNING id",
            Long.class,
            empresaId,
            OUTRO_EMAIL);
    Long contaId = criarConta(outroUsuario);
    jdbc.update("UPDATE conta_a_pagar SET pago = true, pago_em = now() WHERE id = ?", contaId);

    ResponseEntity<String> estorno = post("/api/contas-a-pagar/" + contaId + "/estornar");

    assertThat(estorno.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(
            jdbc.queryForObject(
                "SELECT pago FROM conta_a_pagar WHERE id = ?", Boolean.class, contaId))
        .isTrue();
  }

  @Test
  @DisplayName("excluir o lançamento que paga uma conta: 409 orientando a desfazer a baixa")
  void excluirLancamentoDaContaDevolve409() {
    Long contaId = criarConta(usuarioId);
    Long lancamentoId = pagar(contaId);

    ResponseEntity<String> exclusao =
        rest.exchange(
            "/api/lancamentos/" + lancamentoId,
            HttpMethod.DELETE,
            new HttpEntity<>(headers()),
            String.class);

    assertThat(exclusao.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(exclusao.getBody())
        .contains(
            "Este lançamento é o pagamento de uma conta. Use 'desfazer baixa' na tela de contas a"
                + " pagar.");
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM lancamento WHERE id = ?", Integer.class, lancamentoId))
        .isEqualTo(1);
  }

  private Long criarConta(Long dono) {
    return jdbc.queryForObject(
        "INSERT INTO conta_a_pagar (empresa_id, usuario_id, categoria_id, descricao, valor, data,"
            + " vencimento, origem) VALUES (?, ?, ?, 'Boleto de luz', ?, ?, ?, 'EXTRATO')"
            + " RETURNING id",
        Long.class,
        empresaId,
        dono,
        categoriaId,
        new BigDecimal("150.00"),
        java.sql.Date.valueOf(LocalDate.of(2026, 11, 20)),
        java.sql.Date.valueOf(LocalDate.of(2026, 12, 10)));
  }

  private Long pagar(Long contaId) {
    ResponseEntity<String> resposta =
        rest.exchange(
            "/api/contas-a-pagar/" + contaId + "/pagar",
            HttpMethod.PATCH,
            new HttpEntity<>("{}", headers()),
            String.class);
    assertThat(resposta.getStatusCode()).as(resposta.getBody()).isEqualTo(HttpStatus.OK);
    return jdbc.queryForObject(
        "SELECT lancamento_id FROM conta_a_pagar WHERE id = ?", Long.class, contaId);
  }

  private ResponseEntity<String> post(String caminho) {
    return rest.exchange(caminho, HttpMethod.POST, new HttpEntity<>(headers()), String.class);
  }

  private HttpHeaders headers() {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setBearerAuth(token);
    return headers;
  }

  private String login() {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    ResponseEntity<String> response =
        rest.postForEntity(
            "/api/auth/login",
            new HttpEntity<>(
                "{\"email\":\"admin@controle.com\",\"senha\":\"%s\"}".formatted(SENHA_FIXTURE),
                headers),
            String.class);
    return mapper.readTree(response.getBody()).get("token").asString();
  }
}
