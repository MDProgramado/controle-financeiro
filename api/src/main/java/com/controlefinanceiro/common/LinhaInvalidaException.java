package com.controlefinanceiro.common;

/**
 * Erro em uma linha de lote de lançamentos (LOT-02): carrega o índice base 0 da linha inválida para
 * que a resposta ProblemDetail informe exatamente qual linha falhou e o lote inteiro seja revertido
 * (tudo-ou-nada).
 */
public class LinhaInvalidaException extends RuntimeException {

  private final int indiceLinha;

  /**
   * @param indiceLinha índice base 0 da linha inválida dentro do lote
   * @param mensagem causa original da falha daquela linha
   */
  public LinhaInvalidaException(int indiceLinha, String mensagem) {
    super("Linha %d inválida: %s".formatted(indiceLinha, mensagem));
    this.indiceLinha = indiceLinha;
  }

  private LinhaInvalidaException(int indiceLinha, String mensagem, Throwable causa) {
    this(indiceLinha, mensagem);
    initCause(causa);
  }

  /**
   * Embrulha a falha de uma linha. Só mensagem de validação de domínio chega ao usuário; qualquer
   * outra (banco, Hibernate, NPE) vira texto genérico e fica como causa, para o log.
   */
  public static LinhaInvalidaException de(int indiceLinha, RuntimeException falha) {
    if (falha instanceof ValidacaoException
        || falha instanceof MonetarioException
        || falha instanceof CategoriaTipoIncompativelException
        || falha instanceof CategoriaNaoEncontradaException
        || falha instanceof NaoAutorizadoException) {
      return new LinhaInvalidaException(indiceLinha, falha.getMessage());
    }
    return new LinhaInvalidaException(indiceLinha, "não foi possível gravar esta linha", falha);
  }

  /**
   * @return índice base 0 da linha inválida no lote.
   */
  public int getIndiceLinha() {
    return indiceLinha;
  }
}
