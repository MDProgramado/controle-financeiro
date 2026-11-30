package com.controlefinanceiro.conta;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Conta fixa na tela, com o vencimento da próxima conta que será gerada. */
public record ContaRecorrenteResponse(
    Long id,
    String descricao,
    BigDecimal valor,
    Long categoriaId,
    String categoriaNome,
    int diaVencimento,
    boolean ativo,
    LocalDate proximoVencimento) {

  public ContaRecorrenteResponse(ContaRecorrente r) {
    this(
        r.getId(),
        r.getDescricao(),
        r.getValor(),
        r.getCategoria().getId(),
        r.getCategoria().getNome(),
        r.getDiaVencimento(),
        r.isAtivo(),
        CalendarioRecorrente.vencimento(r.getProximaGeracao(), r.getDiaVencimento()));
  }
}
