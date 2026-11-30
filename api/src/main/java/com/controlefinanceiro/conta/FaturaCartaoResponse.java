package com.controlefinanceiro.conta;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Fatura de cartão na tela de contas a pagar.
 *
 * @param total soma das contas (itens) da fatura
 * @param itens quantidade de contas da fatura
 * @param pagos quantas delas já estão pagas
 */
public record FaturaCartaoResponse(
    Long id,
    LocalDate mesReferencia,
    LocalDate dataVencimento,
    BigDecimal total,
    int itens,
    int pagos) {}
