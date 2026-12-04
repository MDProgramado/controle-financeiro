package com.controlefinanceiro.db.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.controlefinanceiro.importacao.Deduplicador;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class V23DedupeImportacaoMigrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  @Autowired private JdbcTemplate jdbc;

  @Test
  void v23IsolaUnicidadePorUsuarioDentroDaEmpresa() {
    String schema = "dedupe23";
    migrar(schema, "22");
    Long empresa = empresa(schema);
    Long usuarioA = usuario(schema, empresa, "a@teste.com");
    Long usuarioB = usuario(schema, empresa, "b@teste.com");
    Long categoria = categoria(schema, empresa);
    migrar(schema, "23");

    jdbc.update(
        "INSERT INTO "
            + schema
            + ".importacao_documento"
            + " (empresa_id, usuario_id, nome_arquivo, tipo_documento, hash_sha256, tamanho_bytes,"
            + " status) VALUES (?, ?, ?, ?, ?, ?, ?)",
        empresa,
        usuarioA,
        "a.pdf",
        "EXTRATO",
        hash('a'),
        10,
        "ANALISADO");
    jdbc.update(
        "INSERT INTO "
            + schema
            + ".importacao_documento"
            + " (empresa_id, usuario_id, nome_arquivo, tipo_documento, hash_sha256, tamanho_bytes,"
            + " status) VALUES (?, ?, ?, ?, ?, ?, ?)",
        empresa,
        usuarioB,
        "b.pdf",
        "EXTRATO",
        hash('a'),
        10,
        "ANALISADO");
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO "
                        + schema
                        + ".importacao_documento"
                        + " (empresa_id, usuario_id, nome_arquivo, tipo_documento, hash_sha256,"
                        + " tamanho_bytes, status) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    empresa,
                    usuarioA,
                    "a2.pdf",
                    "EXTRATO",
                    hash('a'),
                    10,
                    "ANALISADO"))
        .isInstanceOf(DataIntegrityViolationException.class);

    String chave = "a".repeat(64);
    jdbc.update(
        "INSERT INTO "
            + schema
            + ".lancamento"
            + " (empresa_id, usuario_id, categoria_id, tipo, valor, data, descricao, chave_dedupe)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        empresa,
        usuarioA,
        categoria,
        "SAIDA",
        new BigDecimal("15.00"),
        LocalDate.of(2026, 11, 3),
        "Uber",
        chave);
    jdbc.update(
        "INSERT INTO "
            + schema
            + ".lancamento"
            + " (empresa_id, usuario_id, categoria_id, tipo, valor, data, descricao, chave_dedupe)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        empresa,
        usuarioB,
        categoria,
        "SAIDA",
        new BigDecimal("15.00"),
        LocalDate.of(2026, 11, 3),
        "Uber",
        chave);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO "
                        + schema
                        + ".lancamento"
                        + " (empresa_id, usuario_id, categoria_id, tipo, valor, data, descricao,"
                        + " chave_dedupe) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    empresa,
                    usuarioA,
                    categoria,
                    "SAIDA",
                    new BigDecimal("15.00"),
                    LocalDate.of(2026, 11, 3),
                    "Uber",
                    chave))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void v24EV25RecalculamChaveComDescricaoEOcorrencia() {
    String schema = "dedupe25";
    migrar(schema, "23");
    Long empresa = empresa(schema);
    Long usuario = usuario(schema, empresa, "c@teste.com");
    Long categoria = categoria(schema, empresa);
    LocalDate data = LocalDate.of(2026, 11, 3);
    BigDecimal valor = new BigDecimal("15.00");
    String legada = Deduplicador.gerarChaveDedupeLegada("SAIDA", data, valor, "Alimentação");

    jdbc.update(
        "INSERT INTO "
            + schema
            + ".lancamento"
            + " (empresa_id, usuario_id, categoria_id, tipo, valor, data, descricao, chave_dedupe)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        empresa,
        usuario,
        categoria,
        "SAIDA",
        valor,
        data,
        "Uber",
        legada);
    Long documentoA = documento(schema, empresa, usuario, 'a');
    Long documentoB = documento(schema, empresa, usuario, 'b');
    item(schema, empresa, usuario, documentoA, data, valor);
    item(schema, empresa, usuario, documentoB, data, valor);

    migrar(schema, "25");

    String chaveLancamento =
        jdbc.queryForObject("SELECT chave_dedupe FROM " + schema + ".lancamento", String.class);
    assertThat(chaveLancamento)
        .isEqualTo(Deduplicador.gerarChaveDedupe("SAIDA", data, valor, "Alimentação", "Uber", 0))
        .isNotEqualTo(legada);

    List<String> chaves =
        jdbc.queryForList(
            "SELECT chave_dedupe FROM " + schema + ".importacao_item ORDER BY id", String.class);
    List<Integer> ocorrencias =
        jdbc.queryForList(
            "SELECT ocorrencia_dedupe FROM " + schema + ".importacao_item ORDER BY id",
            Integer.class);
    assertThat(ocorrencias).containsExactly(0, 1);
    assertThat(chaves)
        .containsExactly(
            Deduplicador.gerarChaveDedupe("SAIDA", data, valor, "Alimentação", "Uber", 0),
            Deduplicador.gerarChaveDedupe("SAIDA", data, valor, "Alimentação", "Uber", 1));
  }

  private void migrar(String schema, String target) {
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas(schema)
        .locations("classpath:db/migration", "classpath:com/controlefinanceiro/db/migration")
        .target(target)
        .load()
        .migrate();
  }

  private Long empresa(String schema) {
    return jdbc.queryForObject(
        "INSERT INTO " + schema + ".empresa (nome) VALUES ('Empresa Dedupe') RETURNING id",
        Long.class);
  }

  private Long usuario(String schema, Long empresa, String email) {
    return jdbc.queryForObject(
        "INSERT INTO "
            + schema
            + ".usuario (empresa_id, email, senha_hash, nome, role, ativo)"
            + " VALUES (?, ?, ?, ?, ?, true) RETURNING id",
        Long.class,
        empresa,
        email,
        "hash",
        "Usuario",
        "USER");
  }

  private Long categoria(String schema, Long empresa) {
    return jdbc.queryForObject(
        "INSERT INTO "
            + schema
            + ".categoria (empresa_id, nome, tipo, ativo)"
            + " VALUES (?, ?, 'SAIDA', true) RETURNING id",
        Long.class,
        empresa,
        "Alimentação");
  }

  private Long documento(String schema, Long empresa, Long usuario, char hash) {
    return jdbc.queryForObject(
        "INSERT INTO "
            + schema
            + ".importacao_documento"
            + " (empresa_id, usuario_id, nome_arquivo, tipo_documento, hash_sha256, tamanho_bytes,"
            + " status) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id",
        Long.class,
        empresa,
        usuario,
        "doc" + hash + ".pdf",
        "EXTRATO",
        hash(hash),
        10,
        "ANALISADO");
  }

  private void item(
      String schema, Long empresa, Long usuario, Long documento, LocalDate data, BigDecimal valor) {
    jdbc.update(
        "INSERT INTO "
            + schema
            + ".importacao_item"
            + " (empresa_id, usuario_id, documento_id, data, descricao, valor, tipo,"
            + " categoria_nome, origem, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        empresa,
        usuario,
        documento,
        data,
        "Uber",
        valor,
        "DESPESA_PAGA",
        "Alimentação",
        "EXTRATO",
        "PENDENTE");
  }

  private static String hash(char caractere) {
    return String.valueOf(caractere).repeat(64);
  }
}
