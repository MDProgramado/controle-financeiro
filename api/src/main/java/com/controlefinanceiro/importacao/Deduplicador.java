package com.controlefinanceiro.importacao;

import com.controlefinanceiro.importacao.model.ImportacaoFatura;
import com.controlefinanceiro.importacao.model.ImportacaoItem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Detecção de duplicidades da importação (fase 5, D-09).
 *
 * <p>A chave atual é SHA-256 de {@code tipo|data|valor|categoria|descricao|ocorrencia} (valor com 2
 * casas e ponto decimal), permitindo duas compras iguais no mesmo dia. A chave legada de 4 campos
 * continua disponível apenas para reconhecer dados gravados antes do PR D. Dinheiro só em {@link
 * BigDecimal}: nenhuma comparação com double.
 */
public final class Deduplicador {

  /** Tolerância para "valor ≈ total da fatura" (centavos). */
  static final BigDecimal TOLERANCIA_CENTAVOS = new BigDecimal("0.05");

  private Deduplicador() {}

  /** Chave de dedupe incluindo descrição normalizada e índice de ocorrência (0..n). */
  public static String gerarChaveDedupe(
      String tipo,
      LocalDate data,
      BigDecimal valor,
      String categoria,
      String descricao,
      int ocorrencia) {
    String base =
        (tipo == null ? "-" : tipo.trim())
            + "|"
            + (data == null ? "-" : data.toString())
            + "|"
            + (valor == null ? "-" : valor.setScale(2, RoundingMode.HALF_EVEN).toPlainString())
            + "|"
            + (categoria == null ? "-" : NormalizadorTexto.normalizar(categoria))
            + "|"
            + (descricao == null ? "-" : NormalizadorTexto.normalizar(descricao))
            + "|"
            + Math.max(0, ocorrencia);
    return sha256(base);
  }

  /**
   * Chave de um item parcelado: a fatura de cada mês repete data da compra, valor e descrição, e só
   * a parcela muda. Sem ela, a 2/10 era descartada como duplicata da 1/10. Compra à vista (sem
   * parcela ou 1 de 1) mantém a chave.
   */
  public static String comParcela(String chave, Integer parcelaAtual, Integer parcelaTotal) {
    if (chave == null || parcelaAtual == null || parcelaTotal == null || parcelaTotal <= 1) {
      return chave;
    }
    return sha256(chave + "|" + parcelaAtual + "/" + parcelaTotal);
  }

  /**
   * Chave do contrato antigo (V3): SHA-256 de {@code tipo|data|valor|categoria}. Mantida apenas
   * para reconhecer lançamentos gravados antes do PR D; código novo deve usar a chave de 6 campos.
   */
  public static String gerarChaveDedupeLegada(
      String tipo, LocalDate data, BigDecimal valor, String categoria) {
    String base =
        (tipo == null ? "-" : tipo.trim())
            + "|"
            + (data == null ? "-" : data.toString())
            + "|"
            + (valor == null ? "-" : valor.setScale(2, RoundingMode.HALF_EVEN).toPlainString())
            + "|"
            + (categoria == null ? "-" : NormalizadorTexto.normalizar(categoria));
    return sha256(base);
  }

  /**
   * Compatibilidade: alias do contrato antigo de 4 campos (ver {@link #gerarChaveDedupeLegada}).
   */
  public static String gerarChaveDedupe(
      String tipo, LocalDate data, BigDecimal valor, String categoria) {
    return gerarChaveDedupeLegada(tipo, data, valor, categoria);
  }

  /** Recomputa as chaves de dedupe de itens (staging IMPORTADO). */
  public static Set<String> chavesDe(List<ImportacaoItem> itens) {
    Set<String> chaves = new HashSet<>();
    if (itens == null) {
      return chaves;
    }
    for (ImportacaoItem item : itens) {
      if (item.getChaveDedupe() != null && !item.getChaveDedupe().isBlank()) {
        chaves.add(item.getChaveDedupe());
        continue;
      }
      chaves.add(
          gerarChaveDedupe(
              tipoCategoria(item.getTipo()),
              item.getData(),
              item.getValor(),
              item.getCategoriaNome(),
              item.getDescricao(),
              item.getOcorrenciaDedupe()));
    }
    return chaves;
  }

  /**
   * @return true se o mesmo lançamento já existe para o tenant (usa {@code chaveDedupe} gravada
   *     quando disponível)
   */
  public static boolean ehDuplicado(ImportacaoItem item, Set<String> chavesExistentes) {
    if (item == null || chavesExistentes == null || chavesExistentes.isEmpty()) {
      return false;
    }
    String chave = item.getChaveDedupe();
    if (chave == null || chave.isBlank()) {
      chave =
          gerarChaveDedupe(
              tipoCategoria(item.getTipo()),
              item.getData(),
              item.getValor(),
              item.getCategoriaNome(),
              item.getDescricao(),
              item.getOcorrenciaDedupe());
    }
    if (chavesExistentes.contains(chave)) {
      return true;
    }
    return chavesExistentes.contains(
        gerarChaveDedupeLegada(
            tipoCategoria(item.getTipo()),
            item.getData(),
            item.getValor(),
            item.getCategoriaNome()));
  }

  private static String tipoCategoria(String tipo) {
    return "RECEITA".equals(tipo) || "ENTRADA".equals(tipo) ? "ENTRADA" : "SAIDA";
  }

  /**
   * Detecta, entre itens de EXTRATO, o pagamento da própria fatura de cartão (D-26): descrição
   * menciona "fatura"/"cartão" e valor ≈ total da fatura (±0,05). Marca o item com alerta {@code
   * FATURA_NO_EXTRATO} (acrescentando ao alerta existente, se houver).
   *
   * @return quantos itens foram marcados
   */
  public static int detetarPagamentoPropriaFatura(
      List<ImportacaoItem> itensExtrato, ImportacaoFatura fatura) {
    if (itensExtrato == null || fatura == null) {
      return 0;
    }
    int marcados = 0;
    for (ImportacaoItem item : itensExtrato) {
      if (!"EXTRATO".equals(item.getOrigem())) {
        continue;
      }
      if (ehPagamentoDeFatura(item.getDescricao())
          && valorProximo(item.getValor(), fatura.getTotal())) {
        item.setAlerta(
            acrescentarAlerta(
                item.getAlerta(),
                "FATURA_NO_EXTRATO: parece o pagamento da própria fatura — não lance de novo"));
        marcados++;
      }
    }
    return marcados;
  }

  /** Descrição menciona fatura ou cartão (sem acento/caixa). */
  static boolean ehPagamentoDeFatura(String descricao) {
    String d = NormalizadorTexto.normalizar(descricao);
    return d.contains("fatura") || d.contains("cartao");
  }

  /** |a − b| ≤ 0,05 (BigDecimal, nunca double). */
  static boolean valorProximo(BigDecimal a, BigDecimal b) {
    if (a == null || b == null) {
      return false;
    }
    return a.subtract(b).abs().compareTo(TOLERANCIA_CENTAVOS) <= 0;
  }

  /** Coluna {@code importacao_item.alerta}: acima disso o banco recusava a confirmação inteira. */
  private static final int MAXIMO_ALERTA = 200;

  /** Concatena alertas do item com separador legível, cortando no tamanho da coluna. */
  static String acrescentarAlerta(String existente, String novo) {
    String alerta = existente == null || existente.isBlank() ? novo : existente + " | " + novo;
    if (alerta == null || alerta.codePointCount(0, alerta.length()) <= MAXIMO_ALERTA) {
      return alerta;
    }
    return alerta.substring(0, alerta.offsetByCodePoints(0, MAXIMO_ALERTA));
  }

  private static String sha256(String base) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(base.getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder(hash.length * 2);
      for (byte b : hash) {
        hex.append(Character.forDigit((b >> 4) & 0xF, 16));
        hex.append(Character.forDigit(b & 0xF, 16));
      }
      return hex.toString();
    } catch (NoSuchAlgorithmException e) {
      // SHA-256 é obrigatório no JDK — impossível na prática
      throw new IllegalStateException("SHA-256 não disponível", e);
    }
  }
}
