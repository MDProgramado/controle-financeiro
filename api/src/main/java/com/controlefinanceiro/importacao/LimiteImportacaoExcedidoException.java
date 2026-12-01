package com.controlefinanceiro.importacao;

/** Teto de uso da importação atingido: vira 429 com a mensagem para o usuário. */
public class LimiteImportacaoExcedidoException extends RuntimeException {
  public LimiteImportacaoExcedidoException(String mensagem) {
    super(mensagem);
  }
}
