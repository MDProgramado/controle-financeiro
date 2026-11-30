package com.controlefinanceiro.common;

/**
 * A operação não cabe no estado atual do recurso (ex.: desfazer a baixa de uma conta que não está
 * paga, excluir o lançamento que paga uma conta). Vira 409 com a mensagem para o usuário.
 */
public class OperacaoConflitanteException extends RuntimeException {
  public OperacaoConflitanteException(String mensagem) {
    super(mensagem);
  }
}
