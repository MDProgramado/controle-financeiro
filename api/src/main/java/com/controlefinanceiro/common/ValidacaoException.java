package com.controlefinanceiro.common;

/**
 * Validação de domínio cuja mensagem foi escrita para o usuário e pode ir na resposta (400).
 *
 * <p>Estende {@link IllegalArgumentException} porque é um argumento inválido; a diferença é que a
 * mensagem de um IllegalArgumentException qualquer (Spring, Hibernate, JDK) nunca chega ao cliente.
 */
public class ValidacaoException extends IllegalArgumentException {

  public ValidacaoException(String mensagem) {
    super(mensagem);
  }
}
