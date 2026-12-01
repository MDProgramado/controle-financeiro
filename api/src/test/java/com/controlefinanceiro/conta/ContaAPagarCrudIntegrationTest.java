package com.controlefinanceiro.conta;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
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

/** CP-2: conta a pagar manual (criar, editar, excluir) e pagar/desfazer a fatura inteira. */
@Testcontainers
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ContaAPagarCrudIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  /** Fixture óbvio de teste: a senha real vive só na env var do serviço (D-04). */
  private static final String SENHA_FIXTURE = "fixture-somente-testes-it";

  private static final String OUTRO_EMAIL = "crud-contas-outro-fixture@controle.com";

  @Autowired private TestRestTemplate rest;
  @Autowired private ObjectMapper mapper;
  @Autowired private JdbcTemplate jdbc;

  private String token;
  private Long empresaId;
  private Long usuarioId;
  private Long categoriaA;
  private Long categoriaB;
  private Long categoriaEntrada;

  @BeforeEach
  void preparar() {
    token = login();
    Map<String, Object> admin =
        jdbc.queryForMap(
            "select id, empresa_id from usuario where email = ?", "admin@controle.com");
    usuarioId = ((Number) admin.get("id")).longValue();
    empresaId = ((Number) admin.get("empresa_id")).longValue();
    categoriaA = categoria("Mercado CP2", "SAIDA");
    categoriaB = categoria("Combustível CP2", "SAIDA");
    categoriaEntrada = categoria("Salário CP2", "ENTRADA");
  }

  @AfterEach
  void limpar() {
    List<Long> categorias = List.of(categoriaA, categoriaB, categoriaEntrada);
    for (Long c : categorias) {
      jdbc.update("DELETE FROM conta_a_pagar WHERE categoria_id = ?", c);
    }
    for (Long c : categorias) {
      jdbc.update("DELETE FROM lancamento WHERE categoria_id = ?", c);
    }
    jdbc.update(
        "DELETE FROM fatura_cartao WHERE documento_id IN"
            + " (SELECT id FROM importacao_documento WHERE nome_arquivo LIKE 'cp2-%')");
    jdbc.update("DELETE FROM importacao_documento WHERE nome_arquivo LIKE 'cp2-%'");
    for (Long c : categorias) {
      jdbc.update("DELETE FROM categoria WHERE id = ?", c);
    }
    jdbc.update("DELETE FROM usuario WHERE email = ?", OUTRO_EMAIL);
  }

  // ---------- CRUD manual ----------

  @Test
  @DisplayName("POST cria conta MANUAL pendente com os campos informados (201)")
  void criaContaManual() {
    ResponseEntity<String> r =
        enviar(
            HttpMethod.POST,
            "/api/contas-a-pagar",
            corpo("Aluguel", "1500.00", "2026-12-10", categoriaA, 1, 12));

    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.CREATED);
    JsonNode conta = mapper.readTree(r.getBody());
    assertThat(conta.get("descricao").asString()).isEqualTo("Aluguel");
    assertThat(conta.get("valor").decimalValue()).isEqualByComparingTo("1500.00");
    assertThat(conta.get("dataVencimento").asString()).isEqualTo("2026-12-10");
    assertThat(conta.get("pago").asBoolean()).isFalse();
    Map<String, Object> linha =
        jdbc.queryForMap(
            "SELECT origem, usuario_id, parcela_atual, parcela_total FROM conta_a_pagar"
                + " WHERE id = ?",
            conta.get("id").asLong());
    assertThat(linha.get("origem")).isEqualTo("MANUAL");
    assertThat(((Number) linha.get("usuario_id")).longValue()).isEqualTo(usuarioId);
    assertThat(linha.get("parcela_atual")).isEqualTo(1);
    assertThat(linha.get("parcela_total")).isEqualTo(12);
  }

  @Test
  @DisplayName("POST valida: 3 casas decimais, valor ≤ 0, categoria de ENTRADA e parcela > total")
  void validaCriacao() {
    assertThat(
            enviar(
                    HttpMethod.POST,
                    "/api/contas-a-pagar",
                    corpo("X", "10.001", "2026-12-10", categoriaA, null, null))
                .getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(
            enviar(
                    HttpMethod.POST,
                    "/api/contas-a-pagar",
                    corpo("X", "0.00", "2026-12-10", categoriaA, null, null))
                .getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(
            enviar(
                    HttpMethod.POST,
                    "/api/contas-a-pagar",
                    corpo("X", "10.00", "2026-12-10", categoriaEntrada, null, null))
                .getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(
            enviar(
                    HttpMethod.POST,
                    "/api/contas-a-pagar",
                    corpo("X", "10.00", "2026-12-10", categoriaA, 5, 3))
                .getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
  }

  @Test
  @DisplayName("PUT edita conta pendente; conta paga → 409")
  void editaSoPendente() {
    Long id = criar("Internet", "100.00", categoriaA);

    ResponseEntity<String> editada =
        enviar(
            HttpMethod.PUT,
            "/api/contas-a-pagar/" + id,
            corpo("Internet fibra", "120.50", "2026-12-15", categoriaB, null, null));
    assertThat(editada.getStatusCode()).as(editada.getBody()).isEqualTo(HttpStatus.OK);
    assertThat(mapper.readTree(editada.getBody()).get("valor").decimalValue())
        .isEqualByComparingTo("120.50");
    assertThat(mapper.readTree(editada.getBody()).get("categoriaId").asLong())
        .isEqualTo(categoriaB);

    pagar(id);
    ResponseEntity<String> paga =
        enviar(
            HttpMethod.PUT,
            "/api/contas-a-pagar/" + id,
            corpo("Outra", "1.00", "2026-12-15", categoriaA, null, null));
    assertThat(paga.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(paga.getBody()).contains("paga");
  }

  @Test
  @DisplayName("DELETE exclui conta pendente (204); conta paga → 409")
  void excluiSoPendente() {
    Long pendente = criar("Seguro", "80.00", categoriaA);
    Long paga = criar("IPTU", "300.00", categoriaA);
    pagar(paga);

    assertThat(enviar(HttpMethod.DELETE, "/api/contas-a-pagar/" + pendente, null).getStatusCode())
        .isEqualTo(HttpStatus.NO_CONTENT);
    assertThat(contar("SELECT count(*) FROM conta_a_pagar WHERE id = ?", pendente)).isZero();
    ResponseEntity<String> r = enviar(HttpMethod.DELETE, "/api/contas-a-pagar/" + paga, null);
    assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
  }

  @Test
  @DisplayName("isolamento: editar/excluir conta de outro usuário → 404, nada muda")
  void isolamentoCrud() {
    Long outro = outroUsuario();
    Long conta = contaDireta(outro, null, categoriaA, "50.00");

    assertThat(
            enviar(
                    HttpMethod.PUT,
                    "/api/contas-a-pagar/" + conta,
                    corpo("Invadida", "1.00", "2026-12-10", categoriaA, null, null))
                .getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(enviar(HttpMethod.DELETE, "/api/contas-a-pagar/" + conta, null).getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(contar("SELECT count(*) FROM conta_a_pagar WHERE id = ?", conta)).isEqualTo(1);
  }

  // ---------- Fatura inteira ----------

  @Test
  @DisplayName("pagar fatura: UM lançamento por categoria com a soma, cada conta ligada ao da sua")
  void pagarFaturaInteira() {
    Long fatura = fatura(usuarioId, "cp2-fatura-1");
    Long c1 = contaDireta(usuarioId, fatura, categoriaA, "100.10");
    Long c2 = contaDireta(usuarioId, fatura, categoriaA, "50.05");
    Long c3 = contaDireta(usuarioId, fatura, categoriaB, "200.00");

    ResponseEntity<String> r =
        enviar(HttpMethod.POST, "/api/faturas-cartao/" + fatura + "/pagar", null);

    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
    List<Map<String, Object>> lancamentos =
        jdbc.queryForList(
            "SELECT categoria_id, valor, tipo, descricao FROM lancamento"
                + " WHERE categoria_id IN (?, ?) ORDER BY categoria_id",
            categoriaA,
            categoriaB);
    assertThat(lancamentos).hasSize(2);
    Map<String, Object> deA =
        lancamentos.stream()
            .filter(l -> ((Number) l.get("categoria_id")).longValue() == categoriaA)
            .findFirst()
            .orElseThrow();
    assertThat((BigDecimal) deA.get("valor")).isEqualByComparingTo("150.15");
    assertThat(deA.get("tipo")).isEqualTo("SAIDA");
    assertThat((String) deA.get("descricao")).startsWith("Fatura 11/2026 — Mercado CP2");
    Long lancA = lancamentoDa(c1);
    assertThat(lancamentoDa(c2)).isEqualTo(lancA);
    assertThat(lancamentoDa(c3)).isNotNull().isNotEqualTo(lancA);
    assertThat(contar("SELECT count(*) FROM conta_a_pagar WHERE fatura_id = ? AND pago", fatura))
        .isEqualTo(3);

    // Listagem de faturas: total, itens e quantos pagos.
    JsonNode lista = mapper.readTree(enviar(HttpMethod.GET, "/api/faturas-cartao", null).getBody());
    JsonNode minha = null;
    for (JsonNode f : lista) {
      if (f.get("id").asLong() == fatura) {
        minha = f;
      }
    }
    assertThat(minha).isNotNull();
    assertThat(minha.get("itens").asInt()).isEqualTo(3);
    assertThat(minha.get("pagos").asInt()).isEqualTo(3);
    assertThat(minha.get("total").decimalValue()).isEqualByComparingTo("350.15");

    // Pagar de novo: nada pendente → 409.
    assertThat(
            enviar(HttpMethod.POST, "/api/faturas-cartao/" + fatura + "/pagar", null)
                .getStatusCode())
        .isEqualTo(HttpStatus.CONFLICT);
  }

  @Test
  @DisplayName(
      "conta paga junto com a fatura: desfazer só ela → 409; desfazer a fatura desfaz tudo")
  void desfazerFatura() {
    Long fatura = fatura(usuarioId, "cp2-fatura-2");
    Long c1 = contaDireta(usuarioId, fatura, categoriaA, "10.00");
    contaDireta(usuarioId, fatura, categoriaA, "20.00");
    contaDireta(usuarioId, fatura, categoriaB, "30.00");
    enviar(HttpMethod.POST, "/api/faturas-cartao/" + fatura + "/pagar", null);

    ResponseEntity<String> individual =
        enviar(HttpMethod.POST, "/api/contas-a-pagar/" + c1 + "/estornar", null);
    assertThat(individual.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(individual.getBody()).contains("fatura");

    ResponseEntity<String> r =
        enviar(HttpMethod.POST, "/api/faturas-cartao/" + fatura + "/estornar", null);

    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
    assertThat(contar("SELECT count(*) FROM conta_a_pagar WHERE fatura_id = ? AND pago", fatura))
        .isZero();
    assertThat(
            contar(
                "SELECT count(*) FROM conta_a_pagar WHERE fatura_id = ? AND lancamento_id IS NOT"
                    + " NULL",
                fatura))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM lancamento WHERE categoria_id IN (?, ?)",
                Integer.class,
                categoriaA,
                categoriaB))
        .isZero();
  }

  @Test
  @DisplayName(
      "conta única da categoria paga com a fatura: desfazer só ela também → 409 (marcada pela"
          + " fatura)")
  void contaUnicaDaCategoriaPagaComAFatura() {
    Long fatura = fatura(usuarioId, "cp2-fatura-3");
    contaDireta(usuarioId, fatura, categoriaA, "10.00");
    Long unica = contaDireta(usuarioId, fatura, categoriaB, "30.00");
    enviar(HttpMethod.POST, "/api/faturas-cartao/" + fatura + "/pagar", null);

    ResponseEntity<String> r =
        enviar(HttpMethod.POST, "/api/contas-a-pagar/" + unica + "/estornar", null);

    assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(contar("SELECT count(*) FROM conta_a_pagar WHERE fatura_id = ? AND pago", fatura))
        .isEqualTo(2);
  }

  @Test
  @DisplayName("desfazer a fatura não desfaz a baixa feita antes, conta a conta")
  void desfazerFaturaPreservaBaixaIndividual() {
    Long fatura = fatura(usuarioId, "cp2-fatura-4");
    Long avulsa = contaDireta(usuarioId, fatura, categoriaA, "10.00");
    contaDireta(usuarioId, fatura, categoriaB, "30.00");
    pagar(avulsa);
    Long lancamentoAvulsa = lancamentoDa(avulsa);
    enviar(HttpMethod.POST, "/api/faturas-cartao/" + fatura + "/pagar", null);

    ResponseEntity<String> r =
        enviar(HttpMethod.POST, "/api/faturas-cartao/" + fatura + "/estornar", null);

    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
    assertThat(lancamentoDa(avulsa)).isEqualTo(lancamentoAvulsa);
    assertThat(contar("SELECT count(*) FROM lancamento WHERE id = ?", lancamentoAvulsa))
        .isEqualTo(1);
    assertThat(contar("SELECT count(*) FROM conta_a_pagar WHERE fatura_id = ? AND pago", fatura))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("item importado (origem CARTAO/EXTRATO) não se edita nem se exclui: 409")
  void itemImportadoNaoSeEdita() {
    Long importada = contaDireta(usuarioId, null, categoriaA, "40.00");

    assertThat(
            enviar(
                    HttpMethod.PUT,
                    "/api/contas-a-pagar/" + importada,
                    corpo("Mudada", "1.00", "2026-12-10", categoriaA, null, null))
                .getStatusCode())
        .isEqualTo(HttpStatus.CONFLICT);
    assertThat(enviar(HttpMethod.DELETE, "/api/contas-a-pagar/" + importada, null).getStatusCode())
        .isEqualTo(HttpStatus.CONFLICT);
  }

  @Test
  @DisplayName("fatura inexistente → 404; desfazer fatura sem contas pagas → 409")
  void faturaInexistenteESemPagas() {
    assertThat(enviar(HttpMethod.POST, "/api/faturas-cartao/999999999/pagar", null).getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    Long fatura = fatura(usuarioId, "cp2-fatura-5");
    contaDireta(usuarioId, fatura, categoriaA, "10.00");
    assertThat(
            enviar(HttpMethod.POST, "/api/faturas-cartao/" + fatura + "/estornar", null)
                .getStatusCode())
        .isEqualTo(HttpStatus.CONFLICT);
  }

  @Test
  @DisplayName("isolamento: pagar/desfazer fatura de outro usuário → 404")
  void isolamentoFatura() {
    Long outro = outroUsuario();
    Long fatura = fatura(outro, "cp2-fatura-outro");
    contaDireta(outro, fatura, categoriaA, "10.00");

    assertThat(
            enviar(HttpMethod.POST, "/api/faturas-cartao/" + fatura + "/pagar", null)
                .getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(
            enviar(HttpMethod.POST, "/api/faturas-cartao/" + fatura + "/estornar", null)
                .getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    JsonNode lista = mapper.readTree(enviar(HttpMethod.GET, "/api/faturas-cartao", null).getBody());
    for (JsonNode f : lista) {
      assertThat(f.get("id").asLong()).isNotEqualTo(fatura);
    }
  }

  // ---------- helpers ----------

  private String corpo(
      String descricao,
      String valor,
      String vencimento,
      Long categoriaId,
      Integer parcelaAtual,
      Integer parcelaTotal) {
    return ("{\"descricao\":\"%s\",\"valor\":%s,\"vencimento\":\"%s\",\"categoriaId\":%d,"
            + "\"parcelaAtual\":%s,\"parcelaTotal\":%s}")
        .formatted(descricao, valor, vencimento, categoriaId, parcelaAtual, parcelaTotal);
  }

  private Long criar(String descricao, String valor, Long categoria) {
    ResponseEntity<String> r =
        enviar(
            HttpMethod.POST,
            "/api/contas-a-pagar",
            corpo(descricao, valor, "2026-12-10", categoria, null, null));
    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.CREATED);
    return mapper.readTree(r.getBody()).get("id").asLong();
  }

  private void pagar(Long contaId) {
    ResponseEntity<String> r =
        enviar(HttpMethod.PATCH, "/api/contas-a-pagar/" + contaId + "/pagar", "{}");
    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
  }

  private Long categoria(String nome, String tipo) {
    return jdbc.queryForObject(
        "INSERT INTO categoria (empresa_id, nome, tipo, pessoal, ativo)"
            + " VALUES (?, ?, ?, false, true) RETURNING id",
        Long.class,
        empresaId,
        nome + " " + System.nanoTime(),
        tipo);
  }

  // ---------- Agregado do contexto da IA (CP-4) ----------

  @Autowired private ContaAPagarRepository contaRepository;
  @Autowired private ContaAPagarService contaService;

  @Test
  @DisplayName(
      "somas em aberto e listagem da IA no Postgres real: só não pagas do usuário, na janela")
  void somaEmAbertoNoBancoReal() {
    java.time.LocalDate hoje = java.time.LocalDate.of(2031, 6, 15);
    contaSimples(usuarioId, "Vencida", "180.50", hoje.minusDays(3), false);
    contaSimples(usuarioId, "Muito antiga", "20.00", hoje.minusYears(2), false);
    contaSimples(usuarioId, "Hoje", "1500.00", hoje, false);
    contaSimples(usuarioId, "Limite", "99.90", hoje.plusDays(7), false);
    contaSimples(usuarioId, "Fora", "400.00", hoje.plusDays(8), false);
    contaSimples(usuarioId, "Paga", "600.00", hoje.minusDays(1), true);
    contaSimples(usuarioId, "Sem vencimento", "77.00", null, false);
    contaSimples(outroUsuario(), "De outro", "999.00", hoje.minusDays(1), false);

    assertThat(contaRepository.somaEmAbertoAte(empresaId, usuarioId, hoje.minusDays(1)))
        .isEqualByComparingTo("200.50");
    assertThat(contaRepository.somaEmAbertoEntre(empresaId, usuarioId, hoje, hoje.plusDays(7)))
        .isEqualByComparingTo("1599.90");
    assertThat(
            contaRepository.somaEmAbertoEntre(
                empresaId, usuarioId, hoje.plusYears(1), hoje.plusYears(2)))
        .isEqualByComparingTo("0");
    // Caminho da ferramenta listar_contas_a_pagar: filtro de pago e datas nulas.
    assertThat(contaService.listar(empresaId, usuarioId, Boolean.FALSE, null, null))
        .extracting(ContaAPagarResponse::descricao)
        .containsExactly("Muito antiga", "Vencida", "Hoje", "Limite", "Fora", "Sem vencimento");
  }

  private void contaSimples(
      Long dono, String descricao, String valor, java.time.LocalDate vencimento, boolean pago) {
    jdbc.update(
        "INSERT INTO conta_a_pagar (empresa_id, usuario_id, categoria_id, descricao, valor, data,"
            + " vencimento, origem, pago) VALUES (?, ?, ?, ?, ?, ?, ?, 'MANUAL', ?)",
        empresaId,
        dono,
        categoriaA,
        descricao,
        new java.math.BigDecimal(valor),
        java.sql.Date.valueOf(java.time.LocalDate.of(2031, 1, 1)),
        vencimento == null ? null : java.sql.Date.valueOf(vencimento),
        pago);
  }

  private Long outroUsuario() {
    return jdbc.queryForObject(
        "INSERT INTO usuario (empresa_id, email, senha_hash, nome, role, ativo)"
            + " VALUES (?, ?, 'hash-fixture', 'Outro', 'USER', true) RETURNING id",
        Long.class,
        empresaId,
        OUTRO_EMAIL);
  }

  private Long fatura(Long dono, String arquivo) {
    Long documento =
        jdbc.queryForObject(
            "INSERT INTO importacao_documento (empresa_id, usuario_id, nome_arquivo,"
                + " tipo_documento, hash_sha256, tamanho_bytes, status)"
                + " VALUES (?, ?, ?, 'CARTAO', ?, 1, 'CONFIRMADO') RETURNING id",
            Long.class,
            empresaId,
            dono,
            arquivo,
            String.format("%064d", System.nanoTime()));
    return jdbc.queryForObject(
        "INSERT INTO fatura_cartao (empresa_id, usuario_id, documento_id, mes_referencia,"
            + " data_vencimento, total) VALUES (?, ?, ?, ?, ?, 0) RETURNING id",
        Long.class,
        empresaId,
        dono,
        documento,
        java.sql.Date.valueOf(LocalDate.of(2026, 11, 1)),
        java.sql.Date.valueOf(LocalDate.of(2026, 12, 10)));
  }

  private Long contaDireta(Long dono, Long fatura, Long categoria, String valor) {
    return jdbc.queryForObject(
        "INSERT INTO conta_a_pagar (empresa_id, usuario_id, fatura_id, categoria_id, descricao,"
            + " valor, data, vencimento, origem) VALUES (?, ?, ?, ?, 'Compra', ?, ?, ?, 'CARTAO')"
            + " RETURNING id",
        Long.class,
        empresaId,
        dono,
        fatura,
        categoria,
        new BigDecimal(valor),
        java.sql.Date.valueOf(LocalDate.of(2026, 11, 5)),
        java.sql.Date.valueOf(LocalDate.of(2026, 12, 10)));
  }

  private Long lancamentoDa(Long conta) {
    return jdbc.queryForObject(
        "SELECT lancamento_id FROM conta_a_pagar WHERE id = ?", Long.class, conta);
  }

  private int contar(String sql, Object arg) {
    Integer n = jdbc.queryForObject(sql, Integer.class, arg);
    return n == null ? 0 : n;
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
