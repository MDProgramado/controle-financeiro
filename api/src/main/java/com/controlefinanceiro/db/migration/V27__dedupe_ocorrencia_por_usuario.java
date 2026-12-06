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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Corrige a V25, que numerou as repetições de uma mesma compra juntando TODOS os usuários. A compra
 * do segundo usuário ficou com ocorrência 1, mas a importação conta do zero: reenviar o extrato em
 * outro arquivo não reconhecia a duplicata.
 *
 * <p>Renumera de 0 em diante por usuário (lançamentos) e por documento e parcela (itens). Só mexe
 * em linha cuja chave gravada confere com a chave de algum {@code n}: chave de lançamento editado
 * depois, de outro contrato ou já com a parcela fica como está.
 */
public class V27__dedupe_ocorrencia_por_usuario extends BaseJavaMigration {

  /** Repetições testadas para descobrir o {@code n} de uma chave gravada em lançamento. */
  private static final int MAXIMO_OCORRENCIAS = 500;

  @Override
  public void migrate(Context context) throws Exception {
    Connection connection = context.getConnection();
    corrigirLancamentos(connection);
    corrigirItens(connection);
  }

  private void corrigirLancamentos(Connection connection) throws SQLException {
    Map<String, List<Linha>> grupos =
        agrupar(
            connection,
            "SELECT l.id, l.empresa_id || '|' || l.usuario_id AS escopo, l.tipo, l.data, l.valor,"
                + " c.nome AS categoria, l.descricao, l.chave_dedupe, -1 AS ocorrencia"
                + " FROM lancamento l JOIN categoria c ON c.id = l.categoria_id"
                + " WHERE l.chave_dedupe IS NOT NULL ORDER BY l.id");
    // Do menor n para o maior: o número novo nunca passa do antigo, então a chave de destino já
    // está livre quando chega a vez da linha (idx_lanc_dedupe é único por usuário). O NOT EXISTS
    // cobre a chave ocupada por um lançamento editado: pula, em vez de derrubar o deploy.
    renumerar(
        connection,
        grupos,
        "WITH n(chave, id) AS (VALUES (CAST(? AS varchar), CAST(? AS bigint)))"
            + " UPDATE lancamento l SET chave_dedupe = n.chave FROM n WHERE l.id = n.id"
            + " AND NOT EXISTS (SELECT 1 FROM lancamento o WHERE o.empresa_id = l.empresa_id"
            + " AND o.usuario_id = l.usuario_id AND o.chave_dedupe = n.chave)",
        false);
  }

  private void corrigirItens(Connection connection) throws SQLException {
    Map<String, List<Linha>> grupos =
        agrupar(
            connection,
            "SELECT i.id, i.documento_id || '|' || COALESCE(i.parcela_atual, 0) || '/'"
                + " || COALESCE(i.parcela_total, 0) AS escopo, i.tipo, i.data, i.valor,"
                + " COALESCE(c.nome, i.categoria_nome, i.descricao) AS categoria, i.descricao,"
                + " i.chave_dedupe, i.ocorrencia_dedupe AS ocorrencia"
                + " FROM importacao_item i LEFT JOIN categoria c ON c.id = i.categoria_id"
                + " WHERE i.chave_dedupe IS NOT NULL ORDER BY i.id");
    renumerar(
        connection,
        grupos,
        "UPDATE importacao_item SET chave_dedupe = ?, ocorrencia_dedupe = ? WHERE id = ?",
        true);
  }

  private Map<String, List<Linha>> agrupar(Connection connection, String sql) throws SQLException {
    Map<String, List<Linha>> grupos = new LinkedHashMap<>();
    try (PreparedStatement consulta = connection.prepareStatement(sql);
        ResultSet rs = consulta.executeQuery()) {
      while (rs.next()) {
        Date data = rs.getDate("data");
        Compra compra =
            new Compra(
                tipoCategoria(rs.getString("tipo")),
                data == null ? null : data.toLocalDate(),
                rs.getBigDecimal("valor"),
                categoria(rs.getString("categoria"), rs.getString("descricao")),
                rs.getString("descricao"));
        int ocorrencia = compra.ocorrenciaDa(rs.getString("chave_dedupe"), rs.getInt("ocorrencia"));
        if (ocorrencia >= 0) {
          grupos
              .computeIfAbsent(
                  rs.getString("escopo") + "|" + compra.chave(0), k -> new ArrayList<>())
              .add(new Linha(rs.getLong("id"), compra, ocorrencia));
        }
      }
    }
    return grupos;
  }

  private void renumerar(
      Connection connection, Map<String, List<Linha>> grupos, String sql, boolean comOcorrencia)
      throws SQLException {
    try (PreparedStatement alteracao = connection.prepareStatement(sql)) {
      for (List<Linha> grupo : grupos.values()) {
        grupo.sort(Comparator.comparingInt(Linha::ocorrencia).thenComparingLong(Linha::id));
        for (int novo = 0; novo < grupo.size(); novo++) {
          Linha linha = grupo.get(novo);
          if (linha.ocorrencia() == novo) {
            continue;
          }
          alteracao.setString(1, linha.compra().chave(novo));
          if (comOcorrencia) {
            alteracao.setInt(2, novo);
            alteracao.setLong(3, linha.id());
          } else {
            alteracao.setLong(2, linha.id());
          }
          alteracao.executeUpdate();
        }
      }
    }
  }

  private record Linha(long id, Compra compra, int ocorrencia) {}

  private record Compra(
      String tipo, LocalDate data, BigDecimal valor, String categoria, String descricao) {

    String chave(int ocorrencia) {
      return Deduplicador.gerarChaveDedupe(tipo, data, valor, categoria, descricao, ocorrencia);
    }

    /** O {@code n} da chave gravada, ou -1 se ela não é desta compra. */
    int ocorrenciaDa(String gravada, int conhecida) {
      if (conhecida >= 0) {
        return chave(conhecida).equals(gravada) ? conhecida : -1;
      }
      for (int n = 0; n <= MAXIMO_OCORRENCIAS; n++) {
        if (chave(n).equals(gravada)) {
          return n;
        }
      }
      return -1;
    }
  }

  /** Mesmas regras da V25: tipo bruto da IA vira o da categoria; sem categoria, a descrição. */
  private static String tipoCategoria(String tipo) {
    return "RECEITA".equals(tipo) || "ENTRADA".equals(tipo) ? "ENTRADA" : "SAIDA";
  }

  private static String categoria(String nome, String descricao) {
    if (nome != null && !nome.isBlank()) {
      return nome;
    }
    return descricao == null ? "-" : descricao;
  }
}
