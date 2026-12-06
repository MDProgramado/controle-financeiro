package com.controlefinanceiro.db.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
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
@SpringBootTest
class V26ContaItemImportadoMigrationTest {

  private static final String S = "item26";

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  @Autowired private JdbcTemplate jdbc;

  @Test
  @DisplayName("liga a conta ao item, preserva duplicata antiga e passa a recusar uma segunda")
  void backfillEUnicidade() {
    migrar("25");
    Long empresa = id("INSERT INTO %s.empresa (nome) VALUES ('E') RETURNING id");
    Long usuario =
        id(
            "INSERT INTO %s.usuario (empresa_id, email, senha_hash, nome, role, ativo)"
                + " VALUES (?, 'v26@teste.com', 'h', 'U', 'USER', true) RETURNING id",
            empresa);
    Long categoria =
        id(
            "INSERT INTO %s.categoria (empresa_id, nome, tipo, ativo)"
                + " VALUES (?, 'C26', 'SAIDA', true) RETURNING id",
            empresa);
    Long documento =
        id(
            "INSERT INTO %s.importacao_documento (empresa_id, usuario_id, nome_arquivo,"
                + " tipo_documento, hash_sha256, tamanho_bytes, status)"
                + " VALUES (?, ?, 'd.pdf', 'CARTAO', repeat('a', 64), 1, 'CONFIRMADO')"
                + " RETURNING id",
            empresa, usuario);
    Long duplicataAntiga = conta(empresa, usuario, categoria);
    Long contaDoItem = conta(empresa, usuario, categoria);
    Long item =
        id(
            "INSERT INTO %s.importacao_item (empresa_id, usuario_id, documento_id, data, descricao,"
                + " valor, tipo, origem, status, conta_a_pagar_id)"
                + " VALUES (?, ?, ?, '2026-11-05', 'X', 10, 'A_PAGAR', 'CARTAO', 'IMPORTADO', ?)"
                + " RETURNING id",
            empresa, usuario, documento, contaDoItem);

    migrar("26");

    assertThat(itemDa(contaDoItem)).isEqualTo(item);
    assertThat(itemDa(duplicataAntiga)).isNull();
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE " + S + ".conta_a_pagar SET importacao_item_id = ? WHERE id = ?",
                    item,
                    duplicataAntiga))
        .isInstanceOf(DataIntegrityViolationException.class);
    // Apagar o item não apaga nem bloqueia a conta.
    jdbc.update("DELETE FROM " + S + ".importacao_item WHERE id = ?", item);
    assertThat(itemDa(contaDoItem)).isNull();
  }

  private Long itemDa(Long conta) {
    return jdbc.queryForObject(
        "SELECT importacao_item_id FROM " + S + ".conta_a_pagar WHERE id = ?", Long.class, conta);
  }

  private Long conta(Long empresa, Long usuario, Long categoria) {
    return id(
        "INSERT INTO %s.conta_a_pagar (empresa_id, usuario_id, categoria_id, descricao, valor,"
            + " data, origem) VALUES (?, ?, ?, 'X', 10, '2026-11-05', 'CARTAO') RETURNING id",
        empresa, usuario, categoria);
  }

  private Long id(String sql, Object... args) {
    return jdbc.queryForObject(sql.formatted(S), Long.class, args);
  }

  private void migrar(String alvo) {
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas(S)
        .locations("classpath:db/migration", "classpath:com/controlefinanceiro/db/migration")
        .target(alvo)
        .load()
        .migrate();
  }
}
