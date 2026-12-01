package com.controlefinanceiro.ai;

import com.controlefinanceiro.common.ServicoIaIndisponivelException;
import java.util.List;

/**
 * Todos os modelos da cascata falharam. Carrega o uso das tentativas que a OpenRouter já cobrou
 * (ex.: resposta de 8000 tokens cortada e com JSON inválido): sem isso, o caso mais caro nunca
 * chegava ao {@code ai_uso_diario} nem ao orçamento diário da importação.
 */
public class CascataEsgotadaException extends ServicoIaIndisponivelException {

  private final transient List<UsoIa> usos;

  public CascataEsgotadaException(String mensagem, List<UsoIa> usos) {
    super(mensagem);
    this.usos = usos == null ? List.of() : List.copyOf(usos);
  }

  public List<UsoIa> usos() {
    return usos;
  }
}
