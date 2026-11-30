package com.controlefinanceiro.conta;

/** Fatura inexistente ou de outro usuário/empresa: 404, sem revelar se existe. */
public class FaturaCartaoNaoEncontradaException extends RuntimeException {
  public FaturaCartaoNaoEncontradaException(String mensagem) {
    super(mensagem);
  }
}
