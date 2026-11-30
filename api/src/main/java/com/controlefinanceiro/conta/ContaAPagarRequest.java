package com.controlefinanceiro.conta;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Conta a pagar criada ou editada na tela (origem MANUAL). Sem empresa, usuário, status ou
 * pagamento: o tenant vem do token e o estado só muda por pagar/desfazer (sem mass assignment).
 *
 * @param valor mesma regra dos lançamentos: positivo, até 12 dígitos inteiros e 2 casas
 * @param categoriaId categoria de SAÍDA da empresa
 */
public record ContaAPagarRequest(
    @NotBlank @Size(max = 200) String descricao,
    @NotNull @Positive @Digits(integer = 12, fraction = 2) BigDecimal valor,
    @NotNull LocalDate vencimento,
    @NotNull Long categoriaId,
    @Positive Integer parcelaAtual,
    @Positive Integer parcelaTotal) {

  /** Parcela atual não passa do total; sem total, sem parcela atual. */
  @JsonIgnore
  @AssertTrue(message = "parcelaAtual deve ser menor ou igual a parcelaTotal")
  public boolean isParcelasCoerentes() {
    if (parcelaAtual == null) {
      return true;
    }
    return parcelaTotal != null && parcelaAtual <= parcelaTotal;
  }
}
