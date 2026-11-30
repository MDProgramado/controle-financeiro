package com.controlefinanceiro.conta;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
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

/** CP-3: contas fixas — CRUD pela API e geração idempotente das contas a pagar. */
@Testcontainers
@AutoConfigureTestRestTemplate
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "contas.recorrentes.na-inicializacao=false")
class ContaRecorrenteIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  /** Fixture óbvio de teste: a senha real vive só na env var do serviço (D-04). */
  private static final String SENHA_FIXTURE = "fixture-somente-testes-it";

  private static final String OUTRO_EMAIL = "recorrente-outro-fixture@controle.com";

  @Autowired private TestRestTemplate rest;
  @Autowired private ObjectMapper mapper;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ContaRecorrenteGerador gerador;

  private String token;
  private Long empresaId;
  private Long usuarioId;
  private Long categoria;

  @BeforeEach
  void preparar() {
    token = login();
    Map<String, Object> admin =
        jdbc.queryForMap(
            "select id, empresa_id from usuario where email = ?", "admin@controle.com");
    usuarioId = ((Number) admin.get("id")).longValue();
    empresaId = ((Number) admin.get("empresa_id")).longValue();
    categoria =
        jdbc.queryForObject(
            "INSERT INTO categoria (empresa_id, nome, tipo, pessoal, ativo)"
                + " VALUES (?, ?, 'SAIDA', false, true) RETURNING id",
            Long.class,
            empresaId,
            "Moradia CP3 " + System.nanoTime());
  }

  @AfterEach
  void limpar() {
    jdbc.update("DELETE FROM conta_a_pagar WHERE categoria_id = ?", categoria);
    jdbc.update("DELETE FROM conta_recorrente WHERE categoria_id = ?", categoria);
    jdbc.update("DELETE FROM categoria WHERE id = ?", categoria);
    jdbc.update("DELETE FROM usuario WHERE email = ?", OUTRO_EMAIL);
  }

  @Test
  @DisplayName("POST cria a conta fixa (201) com o próximo vencimento; GET lista")
  void criaELista() {
    ResponseEntity<String> r =
        enviar(HttpMethod.POST, "/api/contas-recorrentes", corpo("Aluguel", "1800.00", 10, null));

    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.CREATED);
    JsonNode criada = mapper.readTree(r.getBody());
    assertThat(criada.get("diaVencimento").asInt()).isEqualTo(10);
    assertThat(criada.get("ativo").asBoolean()).isTrue();
    assertThat(criada.get("proximoVencimento").asString()).endsWith("-10");
    JsonNode lista =
        mapper.readTree(enviar(HttpMethod.GET, "/api/contas-recorrentes", null).getBody());
    assertThat(lista.findValuesAsString("descricao")).contains("Aluguel");
  }

  @Test
  @DisplayName("valida dia 1..31, valor e categoria de SAÍDA")
  void valida() {
    assertThat(
            enviar(HttpMethod.POST, "/api/contas-recorrentes", corpo("X", "10.00", 32, null))
                .getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(
            enviar(HttpMethod.POST, "/api/contas-recorrentes", corpo("X", "0.00", 5, null))
                .getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
  }

  @Test
  @DisplayName("gera com 10 dias de antecedência, uma vez só por competência (idempotente)")
  void geraNaJanelaEUmaVezSo() {
    Long id = recorrente(usuarioId, 15, "2026-12-01", true);

    assertThat(gerador.gerarPendentes(LocalDate.of(2026, 12, 4))).isZero();
    assertThat(gerador.gerarPendentes(LocalDate.of(2026, 12, 5))).isEqualTo(1);
    assertThat(gerador.gerarPendentes(LocalDate.of(2026, 12, 5))).isZero();

    List<Map<String, Object>> contas = contasDa(id);
    assertThat(contas).hasSize(1);
    Map<String, Object> conta = contas.get(0);
    assertThat(conta.get("vencimento").toString()).isEqualTo("2026-12-15");
    assertThat(conta.get("competencia").toString()).isEqualTo("2026-12-01");
    assertThat(conta.get("origem")).isEqualTo("RECORRENTE");
    assertThat(((Number) conta.get("usuario_id")).longValue()).isEqualTo(usuarioId);
    assertThat(((Number) conta.get("empresa_id")).longValue()).isEqualTo(empresaId);
    assertThat(proximaGeracao(id)).isEqualTo("2027-01-01");

    // Duas execuções concorrentes (ou um retrocesso): o índice único segura a duplicata.
    jdbc.update("UPDATE conta_recorrente SET proxima_geracao = '2026-12-01' WHERE id = ?", id);
    assertThat(gerador.gerarPendentes(LocalDate.of(2026, 12, 5))).isZero();
    assertThat(contasDa(id)).hasSize(1);
  }

  @Test
  @DisplayName("dia 31 em fevereiro vence no último dia do mês")
  void dia31EmFevereiro() {
    Long id = recorrente(usuarioId, 31, "2027-02-01", true);

    gerador.gerarPendentes(LocalDate.of(2027, 2, 20));

    assertThat(contasDa(id))
        .singleElement()
        .satisfies(c -> assertThat(c.get("vencimento").toString()).isEqualTo("2027-02-28"));
  }

  @Test
  @DisplayName("recupera atraso: gera todas as competências que já entraram na janela")
  void recuperaAtraso() {
    Long id = recorrente(usuarioId, 10, "2026-09-01", true);

    // 30/11: setembro, outubro e novembro venceram; dezembro (10/12) entra na janela de 10 dias.
    assertThat(gerador.gerarPendentes(LocalDate.of(2026, 11, 30))).isEqualTo(4);

    assertThat(contasDa(id))
        .extracting(c -> c.get("vencimento").toString())
        .containsExactly("2026-09-10", "2026-10-10", "2026-11-10", "2026-12-10");
    assertThat(proximaGeracao(id)).isEqualTo("2027-01-01");
  }

  @Test
  @DisplayName("usuário desativado não acumula contas geradas")
  void usuarioDesativadoNaoGera() {
    Long outro =
        jdbc.queryForObject(
            "INSERT INTO usuario (empresa_id, email, senha_hash, nome, role, ativo)"
                + " VALUES (?, ?, 'hash-fixture', 'Outro', 'USER', false) RETURNING id",
            Long.class,
            empresaId,
            OUTRO_EMAIL);
    Long id = recorrente(outro, 15, "2026-12-01", true);

    assertThat(gerador.gerarPendentes(LocalDate.of(2026, 12, 10))).isZero();
    assertThat(contasDa(id)).isEmpty();
  }

  @Test
  @DisplayName("virada de ano: dezembro gera e a próxima competência vai para janeiro")
  void viradaDeAno() {
    Long id = recorrente(usuarioId, 5, "2026-12-01", true);

    gerador.gerarPendentes(LocalDate.of(2026, 12, 1));

    assertThat(proximaGeracao(id)).isEqualTo("2027-01-01");
    assertThat(gerador.gerarPendentes(LocalDate.of(2026, 12, 26))).isEqualTo(1); // 05/01 - 10
    assertThat(proximaGeracao(id)).isEqualTo("2027-02-01");
  }

  @Test
  @DisplayName("conta gerada pela fixa (RECORRENTE) pode ser ajustada no mês: editar e excluir")
  void contaGeradaPodeSerAjustada() {
    Long id = recorrente(usuarioId, 15, "2026-12-01", true);
    gerador.gerarPendentes(LocalDate.of(2026, 12, 10));
    Long conta =
        jdbc.queryForObject("SELECT id FROM conta_a_pagar WHERE recorrente_id = ?", Long.class, id);

    ResponseEntity<String> editada =
        enviar(
            HttpMethod.PUT,
            "/api/contas-a-pagar/" + conta,
            "{\"descricao\":\"Luz de dezembro\",\"valor\":231.47,\"vencimento\":\"2026-12-15\","
                + "\"categoriaId\":%d}".formatted(categoria));
    assertThat(editada.getStatusCode()).as(editada.getBody()).isEqualTo(HttpStatus.OK);

    assertThat(enviar(HttpMethod.DELETE, "/api/contas-a-pagar/" + conta, null).getStatusCode())
        .isEqualTo(HttpStatus.NO_CONTENT);
    // Excluir a do mês não faz o job gerar de novo a mesma competência.
    assertThat(gerador.gerarPendentes(LocalDate.of(2026, 12, 11))).isZero();
  }

  @Test
  @DisplayName("reativar não cobra os meses em que ficou pausada")
  void reativarNaoCobraMesesPausados() {
    Long id = recorrente(usuarioId, 28, "2026-01-01", false);

    ResponseEntity<String> r =
        enviar(
            HttpMethod.PUT, "/api/contas-recorrentes/" + id, corpo("Aluguel", "1800.00", 28, true));

    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
    // Nenhuma conta de 2026-01 até o mês passado.
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM conta_a_pagar WHERE recorrente_id = ? AND vencimento <"
                    + " date_trunc('month', now() AT TIME ZONE 'America/Sao_Paulo')",
                Integer.class,
                id))
        .isZero();
  }

  @Test
  @DisplayName("conta fixa inativa não gera")
  void inativaNaoGera() {
    Long id = recorrente(usuarioId, 15, "2026-12-01", false);

    assertThat(gerador.gerarPendentes(LocalDate.of(2026, 12, 10))).isZero();
    assertThat(contasDa(id)).isEmpty();
  }

  @Test
  @DisplayName("isolamento: editar/excluir conta fixa de outro usuário → 404; lista não mostra")
  void isolamento() {
    Long outro =
        jdbc.queryForObject(
            "INSERT INTO usuario (empresa_id, email, senha_hash, nome, role, ativo)"
                + " VALUES (?, ?, 'hash-fixture', 'Outro', 'USER', true) RETURNING id",
            Long.class,
            empresaId,
            OUTRO_EMAIL);
    Long id = recorrente(outro, 15, "2026-12-01", true);

    assertThat(
            enviar(HttpMethod.PUT, "/api/contas-recorrentes/" + id, corpo("X", "1.00", 5, true))
                .getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(enviar(HttpMethod.DELETE, "/api/contas-recorrentes/" + id, null).getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    JsonNode lista =
        mapper.readTree(enviar(HttpMethod.GET, "/api/contas-recorrentes", null).getBody());
    for (JsonNode r : lista) {
      assertThat(r.get("id").asLong()).isNotEqualTo(id);
    }
  }

  @Test
  @DisplayName("excluir a conta fixa mantém as contas já geradas (só desvincula)")
  void excluirMantemGeradas() {
    Long id = recorrente(usuarioId, 15, "2026-12-01", true);
    gerador.gerarPendentes(LocalDate.of(2026, 12, 10));

    assertThat(enviar(HttpMethod.DELETE, "/api/contas-recorrentes/" + id, null).getStatusCode())
        .isEqualTo(HttpStatus.NO_CONTENT);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM conta_a_pagar WHERE categoria_id = ? AND recorrente_id IS NULL",
                Integer.class,
                categoria))
        .isEqualTo(1);
  }

  private Long recorrente(Long dono, int dia, String proximaGeracao, boolean ativo) {
    return jdbc.queryForObject(
        "INSERT INTO conta_recorrente (empresa_id, usuario_id, categoria_id, descricao, valor,"
            + " dia_vencimento, ativo, proxima_geracao) VALUES (?, ?, ?, 'Aluguel', 1800.00, ?,"
            + " ?, ?::date) RETURNING id",
        Long.class,
        empresaId,
        dono,
        categoria,
        dia,
        ativo,
        proximaGeracao);
  }

  private List<Map<String, Object>> contasDa(Long recorrente) {
    return jdbc.queryForList(
        "SELECT vencimento, competencia, origem, usuario_id, empresa_id FROM conta_a_pagar"
            + " WHERE recorrente_id = ? ORDER BY competencia",
        recorrente);
  }

  private String proximaGeracao(Long id) {
    return jdbc.queryForObject(
            "SELECT proxima_geracao FROM conta_recorrente WHERE id = ?", java.sql.Date.class, id)
        .toString();
  }

  private String corpo(String descricao, String valor, int dia, Boolean ativo) {
    return ("{\"descricao\":\"%s\",\"valor\":%s,\"categoriaId\":%d,\"diaVencimento\":%d,"
            + "\"ativo\":%s}")
        .formatted(descricao, valor, categoria, dia, ativo);
  }

  private ResponseEntity<String> enviar(HttpMethod metodo, String caminho, String corpo) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setBearerAuth(token);
    return rest.exchange(caminho, metodo, new HttpEntity<>(corpo, headers), String.class);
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
