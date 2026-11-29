package com.controlefinanceiro;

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
import tools.jackson.databind.ObjectMapper;

/**
 * Valores monetários grandes saem no JSON da API como número plano com 2 casas ({@code
 * 1000000.00}), nunca em notação científica ({@code 1.0E6}, {@code 1E+6}). Confere também que a
 * chave {@code spring.jackson.write.write-bigdecimal-as-plain} do Boot 4.1 está ligada ao
 * ObjectMapper da aplicação: no Jackson 3 o recurso é um {@code StreamWriteFeature}, e chave com
 * nome errado é ignorada em silêncio.
 */
@Testcontainers
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BigDecimalJsonIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  /** Fixture óbvio de teste: a senha real vive só na env var do serviço (D-04). */
  private static final String SENHA_FIXTURE = "fixture-somente-testes-it";

  @Autowired private TestRestTemplate rest;
  @Autowired private ObjectMapper mapper;
  @Autowired private JdbcTemplate jdbc;

  private String token;
  private Long categoriaId;

  @BeforeEach
  void preparar() {
    token = login();
    HttpHeaders headers = headers();
    ResponseEntity<String> categoria =
        rest.exchange(
            "/api/categorias",
            HttpMethod.POST,
            new HttpEntity<>(
                "{\"nome\":\"Imóvel "
                    + System.nanoTime()
                    + "\",\"tipo\":\"SAIDA\",\"pessoal\":false}",
                headers),
            String.class);
    assertThat(categoria.getStatusCode()).as(categoria.getBody()).isEqualTo(HttpStatus.CREATED);
    categoriaId = mapper.readTree(categoria.getBody()).get("id").asLong();
  }

  @AfterEach
  void limpar() {
    jdbc.update("DELETE FROM conta_a_pagar WHERE categoria_id = ?", categoriaId);
    jdbc.update("DELETE FROM lancamento WHERE categoria_id = ?", categoriaId);
    jdbc.update("DELETE FROM categoria WHERE id = ?", categoriaId);
  }

  @Test
  @DisplayName("ObjectMapper da aplicação escreve BigDecimal plano (chave do Boot 4.1 ligada)")
  void mapperEscreveBigDecimalPlano() {
    // Sem o recurso ligado, o Jackson escreveria "1E+6" (BigDecimal.toString com escala negativa).
    assertThat(mapper.writeValueAsString(new BigDecimal("1E+6"))).isEqualTo("1000000");
    assertThat(mapper.writeValueAsString(Map.of("valor", new BigDecimal("1000000.00"))))
        .isEqualTo("{\"valor\":1000000.00}");
  }

  @Test
  @DisplayName("lançamento de 1000000.00: o JSON da API devolve exatamente 1000000.00")
  void lancamentoDeUmMilhao() {
    ResponseEntity<String> criado =
        rest.exchange(
            "/api/lancamentos",
            HttpMethod.POST,
            new HttpEntity<>(
                "{\"categoriaId\":%d,\"tipo\":\"SAIDA\",\"valor\":1000000.00,\"data\":\"%s\",\"descricao\":\"Apartamento\"}"
                    .formatted(categoriaId, LocalDate.now()),
                headers()),
            String.class);

    assertThat(criado.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(criado.getBody())
        .contains("\"valor\":1000000.00")
        .doesNotContain("E+")
        .doesNotContain("E6");

    Long id = mapper.readTree(criado.getBody()).get("id").asLong();
    ResponseEntity<String> lido =
        rest.exchange(
            "/api/lancamentos/" + id, HttpMethod.GET, new HttpEntity<>(headers()), String.class);
    assertThat(lido.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(lido.getBody()).contains("\"valor\":1000000.00");
  }

  @Test
  @DisplayName("conta a pagar de 1000000.00: o JSON da API devolve exatamente 1000000.00")
  void contaAPagarDeUmMilhao() {
    Map<String, Object> admin =
        jdbc.queryForMap(
            "select id, empresa_id from usuario where email = ?", "admin@controle.com");
    jdbc.update(
        "INSERT INTO conta_a_pagar (empresa_id, usuario_id, categoria_id, descricao, valor, data,"
            + " vencimento, origem) VALUES (?, ?, ?, ?, ?, ?, ?, 'CARTAO')",
        admin.get("empresa_id"),
        admin.get("id"),
        categoriaId,
        "Fatura grande",
        new BigDecimal("1000000.00"),
        java.sql.Date.valueOf(LocalDate.now()),
        java.sql.Date.valueOf(LocalDate.now().plusDays(10)));

    ResponseEntity<String> lista =
        rest.exchange(
            "/api/contas-a-pagar", HttpMethod.GET, new HttpEntity<>(headers()), String.class);

    assertThat(lista.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(lista.getBody())
        .contains("\"valor\":1000000.00")
        .doesNotContain("E+")
        .doesNotContain("E6");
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
