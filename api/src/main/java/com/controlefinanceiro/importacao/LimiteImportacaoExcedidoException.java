package com.controlefinanceiro.importacao;

/** Teto de uso da importação atingido: vira 429 com a mensagem para o usuário. */
public class LimiteImportacaoExcedidoException extends RuntimeException {

  private static final long RETRY_AFTER_PADRAO_SEGUNDOS = 3600;

  private final long retryAfterSegundos;

  public LimiteImportacaoExcedidoException(String mensagem) {
    this(mensagem, RETRY_AFTER_PADRAO_SEGUNDOS);
  }

  public LimiteImportacaoExcedidoException(String mensagem, long retryAfterSegundos) {
    super(mensagem);
    this.retryAfterSegundos = Math.max(1, retryAfterSegundos);
  }

  /** Segundos sugeridos no header Retry-After. */
  public long retryAfterSegundos() {
    return retryAfterSegundos;
  }
}
