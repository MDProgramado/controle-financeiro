package com.controlefinanceiro.conta;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Conta fixa criada ou editada na tela. Sem empresa, usuário nem próxima geração: o tenant vem do
 * token e a próxima geração é calculada (sem mass assignment).
 *
 * @param ativo na criação, nulo = ativa
 */
public record ContaRecorrenteRequest(
    @NotBlank @Size(max = 200) String descricao,
    @NotNull @Positive @Digits(integer = 12, fraction = 2) BigDecimal valor,
    @NotNull Long categoriaId,
    @NotNull @Min(1) @Max(31) Integer diaVencimento,
    Boolean ativo) {}
