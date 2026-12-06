package com.controlefinanceiro.db.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.controlefinanceiro.importacao.Deduplicador;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest
class V27DedupePorUsuarioMigrationTest {

  private static final String S = "dedupe27";
  private static final LocalDate DATA = LocalDate.of(2026, 11, 3);

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  @Autowired private JdbcTemplate jdbc;

  @Test
  @DisplayName("renumera por usuário e por documento; não toca em chave que não confere")
  void renumeraPorUsuario() {
    migrar("26");
    Long empresa = id("INSERT INTO %s.empresa (nome) VALUES ('E') RETURNING id");
    Long categoria =
        id(
            "INSERT INTO %s.categoria (empresa_id, nome, tipo, ativo)"
                + " VALUES (?, 'C27', 'SAIDA', true) RETURNING id",
            empresa);
    Long ana = usuario(empresa, "ana27@teste.com");
    Long bia = usuario(empresa, "bia27@teste.com");
    // Como a V25 deixou: Ana com 0; Bia com 1 e 2 (duas compras iguais dela).
    Long daAna = lancamento(empresa, ana, categoria, chave(0));
    Long biaPrimeira = lancamento(empresa, bia, categoria, chave(1));
    Long biaSegunda = lancamento(empresa, bia, categoria, chave(2));
    String outraChave = "f".repeat(64); // lançamento editado depois: a chave não confere mais
    Long editado = lancamento(empresa, ana, categoria, outraChave);

    // Caio: um lançamento editado (valor mudou) ainda ocupa a chave 0; a migration não pode falhar.
    Long caio = usuario(empresa, "caio27@teste.com");
    Long ocupante = lancamento(empresa, caio, categoria, chave(0));
    jdbc.update("UPDATE " + S + ".lancamento SET valor = 99 WHERE id = ?", ocupante);
    Long doCaio = lancamento(empresa, caio, categoria, chave(1));

    Long docAna = documento(empresa, ana, 'a');
    Long docBia = documento(empresa, bia, 'b');
    item(empresa, ana, docAna, categoria, 0, null);
    Long itemBia = item(empresa, bia, docBia, categoria, 1, null);
    Long parcela1 = item(empresa, bia, docBia, categoria, 2, 1);
    Long parcela2 = item(empresa, bia, docBia, categoria, 3, 2);

    migrar("27");

    assertThat(chaveDe("lancamento", daAna)).isEqualTo(chave(0));
    assertThat(chaveDe("lancamento", biaPrimeira)).isEqualTo(chave(0));
    assertThat(chaveDe("lancamento", biaSegunda)).isEqualTo(chave(1));
    assertThat(chaveDe("lancamento", editado)).isEqualTo(outraChave);
    assertThat(chaveDe("lancamento", ocupante)).isEqualTo(chave(0));
    assertThat(chaveDe("lancamento", doCaio)).isEqualTo(chave(1));
    for (Long item : new Long[] {itemBia, parcela1, parcela2}) {
      assertThat(chaveDe("importacao_item", item)).isEqualTo(chave(0));
      assertThat(
              jdbc.queryForObject(
                  "SELECT ocorrencia_dedupe FROM " + S + ".importacao_item WHERE id = ?",
                  Integer.class,
                  item))
          .isZero();
    }
  }

  private static String chave(int ocorrencia) {
    return Deduplicador.gerarChaveDedupe(
        "SAIDA", DATA, new BigDecimal("15.00"), "C27", "Uber", ocorrencia);
  }

  private String chaveDe(String tabela, Long id) {
    return jdbc.queryForObject(
        "SELECT chave_dedupe FROM " + S + "." + tabela + " WHERE id = ?", String.class, id);
  }

  private Long usuario(Long empresa, String email) {
    return id(
        "INSERT INTO %s.usuario (empresa_id, email, senha_hash, nome, role, ativo)"
            + " VALUES (?, ?, 'h', 'U', 'USER', true) RETURNING id",
        empresa, email);
  }

  private Long lancamento(Long empresa, Long usuario, Long categoria, String chave) {
    return id(
        "INSERT INTO %s.lancamento (empresa_id, usuario_id, categoria_id, tipo, valor, data,"
            + " descricao, chave_dedupe) VALUES (?, ?, ?, 'SAIDA', 15, ?, 'Uber', ?) RETURNING id",
        empresa, usuario, categoria, DATA, chave);
  }

  private Long documento(Long empresa, Long usuario, char hash) {
    return id(
        "INSERT INTO %s.importacao_documento (empresa_id, usuario_id, nome_arquivo,"
            + " tipo_documento, hash_sha256, tamanho_bytes, status)"
            + " VALUES (?, ?, 'd.pdf', 'EXTRATO', ?, 1, 'CONFIRMADO') RETURNING id",
        empresa, usuario, String.valueOf(hash).repeat(64));
  }

  private Long item(
      Long empresa, Long usuario, Long documento, Long categoria, int ocorrencia, Integer parcela) {
    return id(
        "INSERT INTO %s.importacao_item (empresa_id, usuario_id, documento_id, data, descricao,"
            + " valor, tipo, categoria_id, origem, status, ocorrencia_dedupe, chave_dedupe,"
            + " parcela_atual, parcela_total) VALUES (?, ?, ?, ?, 'Uber', 15, 'DESPESA_PAGA', ?,"
            + " 'EXTRATO', 'IMPORTADO', ?, ?, ?, ?) RETURNING id",
        empresa,
        usuario,
        documento,
        DATA,
        categoria,
        ocorrencia,
        chave(ocorrencia),
        parcela,
        parcela == null ? null : 10);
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
