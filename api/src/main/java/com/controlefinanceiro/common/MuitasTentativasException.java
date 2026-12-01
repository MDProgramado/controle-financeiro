package com.controlefinanceiro.common;

/** Freio de força bruta (login): vira 429 com mensagem genérica. */
public class MuitasTentativasException extends RuntimeException {
  public MuitasTentativasException(String mensagem) {
    super(mensagem);
  }
}
