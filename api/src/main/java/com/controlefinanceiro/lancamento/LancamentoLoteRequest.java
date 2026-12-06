package com.controlefinanceiro.lancamento;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** DTO de lote (LOT-01/02). As linhas cascateiam as constraints de {@link LancamentoRequest}. */
public record LancamentoLoteRequest(
    @Valid @Size(max = 500, message = "Limite de 500 linhas excedido para lote de lançamentos")
        List<LancamentoLinha> linhas) {

  /** Uma linha do lote — mesmos campos de {@link LancamentoRequest}, sem tenant. */
  public record LancamentoLinha(
      @NotNull Long categoriaId,
      @NotNull String tipo,
      @NotNull @Digits(integer = 12, fraction = 2) BigDecimal valor,
      @NotNull LocalDate data,
      @Size(max = 200, message = "deve ter no máximo 200 caracteres") String descricao) {

    public LancamentoRequest toRequest() {
      return new LancamentoRequest(categoriaId, tipo, valor, data, descricao);
    }
  }
}
