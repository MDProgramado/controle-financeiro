package com.controlefinanceiro.db.migration;

import com.controlefinanceiro.importacao.Deduplicador;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Recalcula as chaves de dedupe antigas com o contrato do PR D: descricao normalizada + ocorrencia.
 *
 * <p>O lancamento guarda {@code tipo=ENTRADA|SAIDA}; o staging guarda o tipo bruto da IA ({@code
 * RECEITA|DESPESA_PAGA|A_PAGAR}), convertido aqui para o mesmo tipo da categoria. A categoria
 * resolvida vem de {@code categoria.nome}; o fallback usa o nome bruto/descricao. A normalizacao e
 * exatamente a de {@link Deduplicador}/{@code NormalizadorTexto}, nunca uma aproximacao SQL que
 * dependa de {@code pgcrypto}. Bases repetidas recebem ocorrencias incrementais para nao colidir
 * com {@code idx_lanc_dedupe}.
 *
 * <p>INF-01: imutavel depois de aplicada; correcao somente em V26+.
 */
public class V25__backfill_dedupe_descricao extends BaseJavaMigration {

  private static final int LOTE = 500;

  @Override
  public void migrate(Context context) throws Exception {
    Connection connection = context.getConnection();
    atualizarLancamentos(connection);
    atualizarItens(connection);
  }

  private void atualizarLancamentos(Connection connection) throws SQLException {
    String select =
        "SELECT l.id, l.tipo, l.data, l.valor, c.nome AS categoria_nome, l.descricao"
            + " FROM lancamento l"
            + " LEFT JOIN categoria c ON c.id = l.categoria_id"
            + " WHERE l.chave_dedupe IS NOT NULL"
            + " ORDER BY l.id";
    List<Atualizacao> atualizacoes = new ArrayList<>();
    Map<String, Integer> proximasOcorrencias = new HashMap<>();
    try (PreparedStatement consulta = connection.prepareStatement(select);
        ResultSet rs = consulta.executeQuery()) {
      while (rs.next()) {
        Chave chave =
            proximaChave(
                proximasOcorrencias,
                rs.getString("tipo"),
                data(rs.getDate("data")),
                rs.getBigDecimal("valor"),
                categoria(rs.getString("categoria_nome"), rs.getString("descricao")),
                rs.getString("descricao"));
        atualizacoes.add(new Atualizacao(rs.getLong("id"), chave.valor(), null));
      }
    }
    aplicar(connection, "UPDATE lancamento SET chave_dedupe = ? WHERE id = ?", atualizacoes);
  }

  private void atualizarItens(Connection connection) throws SQLException {
    String select =
        "SELECT i.id, i.tipo, i.data, i.valor,"
            + " COALESCE(c.nome, i.categoria_nome, i.descricao) AS categoria_nome,"
            + " i.descricao"
            + " FROM importacao_item i"
            + " LEFT JOIN categoria c ON c.id = i.categoria_id"
            + " ORDER BY i.id";
    List<Atualizacao> atualizacoes = new ArrayList<>();
    Map<String, Integer> proximasOcorrencias = new HashMap<>();
    try (PreparedStatement consulta = connection.prepareStatement(select);
        ResultSet rs = consulta.executeQuery()) {
      while (rs.next()) {
        Chave chave =
            proximaChave(
                proximasOcorrencias,
                tipoCategoria(rs.getString("tipo")),
                data(rs.getDate("data")),
                rs.getBigDecimal("valor"),
                categoria(rs.getString("categoria_nome"), rs.getString("descricao")),
                rs.getString("descricao"));
        atualizacoes.add(new Atualizacao(rs.getLong("id"), chave.valor(), chave.ocorrencia()));
      }
    }
    aplicar(
        connection,
        "UPDATE importacao_item SET chave_dedupe = ?, ocorrencia_dedupe = ? WHERE id = ?",
        atualizacoes);
  }

  private void aplicar(Connection connection, String sql, List<Atualizacao> atualizacoes)
      throws SQLException {
    try (PreparedStatement alteracao = connection.prepareStatement(sql)) {
      int pendentes = 0;
      for (Atualizacao atualizacao : atualizacoes) {
        alteracao.setString(1, atualizacao.chave());
        if (atualizacao.ocorrencia() == null) {
          alteracao.setLong(2, atualizacao.id());
        } else {
          alteracao.setInt(2, atualizacao.ocorrencia());
          alteracao.setLong(3, atualizacao.id());
        }
        alteracao.addBatch();
        if (++pendentes % LOTE == 0) {
          alteracao.executeBatch();
        }
      }
      alteracao.executeBatch();
    }
  }

  private static Chave proximaChave(
      Map<String, Integer> proximasOcorrencias,
      String tipo,
      LocalDate data,
      BigDecimal valor,
      String categoria,
      String descricao) {
    String base = Deduplicador.gerarChaveDedupe(tipo, data, valor, categoria, descricao, 0);
    int ocorrencia = proximasOcorrencias.getOrDefault(base, 0);
    proximasOcorrencias.put(base, ocorrencia + 1);
    return new Chave(
        Deduplicador.gerarChaveDedupe(tipo, data, valor, categoria, descricao, ocorrencia),
        ocorrencia);
  }

  private record Chave(String valor, int ocorrencia) {}

  private record Atualizacao(long id, String chave, Integer ocorrencia) {}

  private static LocalDate data(Date data) {
    return data == null ? null : data.toLocalDate();
  }

  private static String categoria(String nome, String descricao) {
    if (nome != null && !nome.isBlank()) {
      return nome;
    }
    return descricao == null ? "-" : descricao;
  }

  private static String tipoCategoria(String tipo) {
    return "RECEITA".equals(tipo) || "ENTRADA".equals(tipo) ? "ENTRADA" : "SAIDA";
  }
}
