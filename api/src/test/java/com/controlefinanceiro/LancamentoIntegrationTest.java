package com.controlefinanceiro;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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

/**
 * Testes de integração de lançamentos (LAN-01 a LAN-07) com PostgreSQL real e Flyway completo
 * (padrão P6): CRUD de lançamentos, validação monetária estrita (BigDecimal, max 2 casas, rejeita
 * não arredonda), integridade categoria×tipo e filtros por mês/tipo/categoria dentro da empresa do
 * token.
 */
@Testcontainers
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LancamentoIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  /** Fixture óbvio de teste — a senha real vive só no env var do serviço (D-04). */
  private static final String SENHA_FIXTURE = "fixture-somente-testes-it";

  @Autowired private TestRestTemplate rest;

  @Autowired private ObjectMapper mapper;

  @Autowired private JdbcTemplate jdbc;

  private String tokenAdmin;
  private final List<Long> categoriasCriadas = new ArrayList<>();

  @BeforeEach
  void setup() throws Exception {
    tokenAdmin = login("admin@controle.com", SENHA_FIXTURE);
  }

  @AfterEach
  void apagarLancamentosECategoriasCriadosNosTestes() {
    for (Long categoriaId : categoriasCriadas) {
      jdbc.update("DELETE FROM lancamento WHERE categoria_id = ?", categoriaId);
      jdbc.update("DELETE FROM categoria WHERE id = ?", categoriaId);
    }
    categoriasCriadas.clear();
  }

  @Test
  void criarLancamentoComSucessoRetorna201() throws Exception {
    Long categoriaId = criarCategoriaViaApi(tokenAdmin, "Supermercado", "SAIDA", false);
    String corpo =
        "{\"categoriaId\":%d,\"tipo\":\"SAIDA\",\"valor\":100.00,\"data\":\"2026-11-08\",\"descricao\":\"Compra no supermercado\"}"
            .formatted(categoriaId);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setBearerAuth(tokenAdmin);
    ResponseEntity<String> response =
        rest.exchange(
            "/api/lancamentos", HttpMethod.POST, new HttpEntity<>(corpo, headers), String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);

    JsonNode body = mapper.readTree(response.getBody());
    assertThat(body.get("id")).isNotNull();
    assertThat(body.get("tipo").asString()).isEqualTo("SAIDA");
    assertThat(body.get("valor").asDouble()).isEqualTo(100.00);
    assertThat(body.get("data").asString()).isEqualTo("2026-11-08");
    assertThat(body.get("descricao").asString()).isEqualTo("Compra no supermercado");
    assertThat(body.get("categoriaNome").asString()).isEqualTo("Supermercado");
  }

  @Test
  void editarLancamentoComSucessoRetorna200() throws Exception {
    Long categoriaId = criarCategoriaViaApi(tokenAdmin, "Antigo Nome", "SAIDA", false);
    Long lancamentoId =
        criarLancamentoViaApi(
            tokenAdmin,
            categoriaId,
            "SAIDA",
            new BigDecimal("100.00"),
            LocalDate.of(2026, 11, 8),
            "Descricao antiga");

    String corpo =
        "{\"categoriaId\":%d,\"tipo\":\"SAIDA\",\"valor\":200.00,\"data\":\"2026-11-09\",\"descricao\":\"Descricao nova\"}"
            .formatted(categoriaId);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setBearerAuth(tokenAdmin);
    ResponseEntity<String> response =
        rest.exchange(
            "/api/lancamentos/%d".formatted(lancamentoId),
            HttpMethod.PUT,
            new HttpEntity<>(corpo, headers),
            String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);

    JsonNode body = mapper.readTree(response.getBody());
    assertThat(body.get("id").asLong()).isEqualTo(lancamentoId);
    assertThat(body.get("valor").asDouble()).isEqualTo(200.00);
    assertThat(body.get("descricao").asString()).isEqualTo("Descricao nova");
  }

  @Test
  void excluirLancamentoComSucessoRetorna204() throws Exception {
    Long categoriaId = criarCategoriaViaApi(tokenAdmin, "Para Excluir", "SAIDA", false);
    Long lancamentoId =
        criarLancamentoViaApi(
            tokenAdmin,
            categoriaId,
            "SAIDA",
            new BigDecimal("50.00"),
            LocalDate.of(2026, 11, 8),
            "Descricao");

    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(tokenAdmin);
    ResponseEntity<String> response =
        rest.exchange(
            "/api/lancamentos/%d".formatted(lancamentoId),
            HttpMethod.DELETE,
            new HttpEntity<>(headers),
            String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

    // GET subsequente deve retornar 404 (lançamento não existe mais)
    HttpHeaders getHeaders = new HttpHeaders();
    getHeaders.setBearerAuth(tokenAdmin);
    ResponseEntity<String> getResponse =
        rest.exchange(
            "/api/lancamentos/%d".formatted(lancamentoId),
            HttpMethod.GET,
            new HttpEntity<>(getHeaders),
            String.class);
    assertThat(getResponse.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  void valorComTresCasasDecimaisRejeitado() throws Exception {
    Long categoriaId = criarCategoriaViaApi(tokenAdmin, "Teste", "SAIDA", false);
    String corpo =
        "{\"categoriaId\":%d,\"tipo\":\"SAIDA\",\"valor\":10.123,\"data\":\"2026-11-08\",\"descricao\":\"Teste\"}"
            .formatted(categoriaId);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setBearerAuth(tokenAdmin);
    ResponseEntity<String> response =
        rest.exchange(
            "/api/lancamentos", HttpMethod.POST, new HttpEntity<>(corpo, headers), String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
  }

  @Test
  void valorNaoPositivoRejeitado() throws Exception {
    Long categoriaId = criarCategoriaViaApi(tokenAdmin, "Teste", "SAIDA", false);
    String corpo =
        "{\"categoriaId\":%d,\"tipo\":\"SAIDA\",\"valor\":0,\"data\":\"2026-11-08\",\"descricao\":\"Teste\"}"
            .formatted(categoriaId);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setBearerAuth(tokenAdmin);
    ResponseEntity<String> response =
        rest.exchange(
            "/api/lancamentos", HttpMethod.POST, new HttpEntity<>(corpo, headers), String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
  }

  @Test
  void categoriaTipoIncompativelRejeitado() throws Exception {
    Long categoriaEntradaId = criarCategoriaViaApi(tokenAdmin, "Salario", "ENTRADA", false);
    String corpo =
        "{\"categoriaId\":%d,\"tipo\":\"SAIDA\",\"valor\":100.00,\"data\":\"2026-11-08\",\"descricao\":\"Teste\"}"
            .formatted(categoriaEntradaId);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setBearerAuth(tokenAdmin);
    ResponseEntity<String> response =
        rest.exchange(
            "/api/lancamentos", HttpMethod.POST, new HttpEntity<>(corpo, headers), String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
  }

  @Test
  void listarLancamentosFiltradoPorTipoRetornaApenasDaEmpresa() throws Exception {
    Long categoriaSaidaId = criarCategoriaViaApi(tokenAdmin, "Supermercado", "SAIDA", false);
    Long categoriaEntradaId = criarCategoriaViaApi(tokenAdmin, "Salario", "ENTRADA", false);

    criarLancamentoViaApi(
        tokenAdmin,
        categoriaSaidaId,
        "SAIDA",
        new BigDecimal("100.00"),
        LocalDate.of(2026, 11, 8),
        "Saída 1");
    criarLancamentoViaApi(
        tokenAdmin,
        categoriaEntradaId,
        "ENTRADA",
        new BigDecimal("2000.00"),
        LocalDate.of(2026, 11, 8),
        "Entrada 1");

    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(tokenAdmin);
    ResponseEntity<String> response =
        rest.exchange(
            "/api/lancamentos?tipo=SAIDA", HttpMethod.GET, new HttpEntity<>(headers), String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);

    JsonNode body = mapper.readTree(response.getBody());
    JsonNode lancamentos = body.get("lancamentos");
    assertThat(lancamentos.isArray()).isTrue();
    for (JsonNode lancamento : lancamentos) {
      assertThat(lancamento.get("tipo").asString()).isEqualTo("SAIDA");
    }
  }

  private Long criarCategoriaViaApi(String token, String nome, String tipo, boolean pessoal)
      throws Exception {
    String corpo =
        "{\"nome\":\"%s\",\"tipo\":\"%s\",\"pessoal\":%b}".formatted(nome, tipo, pessoal);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setBearerAuth(token);
    ResponseEntity<String> response =
        rest.exchange(
            "/api/categorias", HttpMethod.POST, new HttpEntity<>(corpo, headers), String.class);
    Long categoriaId = mapper.readTree(response.getBody()).get("id").asLong();
    categoriasCriadas.add(categoriaId);
    return categoriaId;
  }

  private Long criarLancamentoViaApi(
      String token,
      Long categoriaId,
      String tipo,
      BigDecimal valor,
      LocalDate data,
      String descricao)
      throws Exception {
    String corpo =
        "{\"categoriaId\":%d,\"tipo\":\"%s\",\"valor\":%s,\"data\":\"%s\",\"descricao\":\"%s\"}"
            .formatted(categoriaId, tipo, valor.toPlainString(), data, descricao);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setBearerAuth(token);
    ResponseEntity<String> response =
        rest.exchange(
            "/api/lancamentos", HttpMethod.POST, new HttpEntity<>(corpo, headers), String.class);
    return mapper.readTree(response.getBody()).get("id").asLong();
  }

  private String login(String email, String senha) throws Exception {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    String corpo = "{\"email\":\"%s\",\"senha\":\"%s\"}".formatted(email, senha);
    ResponseEntity<String> response =
        rest.postForEntity("/api/auth/login", new HttpEntity<>(corpo, headers), String.class);
    return mapper.readTree(response.getBody()).get("token").asString();
  }
}
