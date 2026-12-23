package com.controlefinanceiro.lancamento;

import static org.assertj.core.api.Assertions.assertThat;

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
 * Filtros de data opcionais nas consultas com PostgreSQL real. O driver manda {@code LocalDate} sem
 * tipo, e {@code :data is null} sozinho fazia o PostgreSQL recusar a consulta ("could not determine
 * data type of parameter"): a lista de lançamentos do mês e o filtro de vencimento davam HTTP 500.
 */
@Testcontainers
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FiltroPorDataIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  private static final String SENHA_FIXTURE = "fixture-somente-testes-it";

  @Autowired private TestRestTemplate rest;

  @Autowired private ObjectMapper mapper;

  @Autowired private JdbcTemplate jdbc;

  private String token;

  @BeforeEach
  void setup() {
    token = login();
  }

  @AfterEach
  void limpar() {
    jdbc.update("DELETE FROM lancamento");
  }

  @Test
  void listaLancamentosDoMes() {
    criarLancamento("2026-11-30", "novembro");
    criarLancamento("2026-12-01", "dezembro");

    ResponseEntity<String> resposta = get("/api/lancamentos?ano=2026&mes=12");

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode corpo = mapper.readTree(resposta.getBody());
    assertThat(corpo.get("total").asLong()).isEqualTo(1);
    assertThat(corpo.get("lancamentos").get(0).get("descricao").asString()).isEqualTo("dezembro");
  }

  @Test
  void listaLancamentosDoAno() {
    criarLancamento("2025-12-31", "ano passado");
    criarLancamento("2026-01-01", "este ano");

    ResponseEntity<String> resposta = get("/api/lancamentos?ano=2026");

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(mapper.readTree(resposta.getBody()).get("total").asLong()).isEqualTo(1);
  }

  @Test
  void listaSemFiltroContinuaFuncionando() {
    criarLancamento("2025-06-10", "antigo");
    criarLancamento("2026-12-01", "recente");

    ResponseEntity<String> resposta = get("/api/lancamentos");

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(mapper.readTree(resposta.getBody()).get("total").asLong()).isEqualTo(2);
  }

  @Test
  void filtraContasPorVencimento() {
    ResponseEntity<String> resposta =
        get("/api/contas-a-pagar?vencimentoDe=2026-12-01&vencimentoAte=2026-12-31");

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.OK);
  }

  private void criarLancamento(String data, String descricao) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(token);
    headers.setContentType(MediaType.APPLICATION_JSON);
    String corpo =
        "{\"categoriaId\":1,\"tipo\":\"SAIDA\",\"valor\":10.00,\"data\":\"%s\",\"descricao\":\"%s\"}"
            .formatted(data, descricao);
    ResponseEntity<String> resposta =
        rest.postForEntity("/api/lancamentos", new HttpEntity<>(corpo, headers), String.class);
    assertThat(resposta.getStatusCode().is2xxSuccessful()).isTrue();
  }

  private ResponseEntity<String> get(String url) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(token);
    return rest.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), String.class);
  }

  private String login() {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    String corpo = "{\"email\":\"admin@controle.com\",\"senha\":\"%s\"}".formatted(SENHA_FIXTURE);
    ResponseEntity<String> resposta =
        rest.postForEntity("/api/auth/login", new HttpEntity<>(corpo, headers), String.class);
    return mapper.readTree(resposta.getBody()).get("token").asString();
  }
}
