package com.controlefinanceiro.conta;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

public record ContaAPagarResponse(
    Long id,
    String descricao,
    BigDecimal valor,
    LocalDate dataVencimento,
    String status,
    Long categoriaId,
    String categoriaNome,
    boolean pago,
    OffsetDateTime pagoEm,
    Long faturaId,
    Integer parcelaAtual,
    Integer parcelaTotal,
    String origem) {

  /**
   * @param hoje data de hoje em America/Sao_Paulo (do {@code Relogio}), nunca a do servidor: às 22h
   *     de São Paulo já é o dia seguinte em UTC e a conta de hoje sairia VENCIDO
   */
  public ContaAPagarResponse(ContaAPagar conta, LocalDate hoje) {
    this(
        conta.getId(),
        conta.getDescricao(),
        conta.getValor(),
        conta.getVencimento(),
        status(conta, hoje),
        conta.getCategoria() == null ? null : conta.getCategoria().getId(),
        conta.getCategoria() == null ? null : conta.getCategoria().getNome(),
        conta.isPago(),
        conta.getPagoEm(),
        conta.getFaturaId(),
        conta.getParcelaAtual(),
        conta.getParcelaTotal(),
        conta.getOrigem());
  }

  private static String status(ContaAPagar conta, LocalDate hoje) {
    if (conta.isPago()) {
      return "PAGO";
    }
    if (conta.getVencimento() != null && conta.getVencimento().isBefore(hoje)) {
      return "VENCIDO";
    }
    return "PENDENTE";
  }
}
