package com.controlefinanceiro.ai.rag;

/**
 * O /embeddings da OpenRouter não tem provedor que atenda à política de dados exigida ({@code
 * data_collection=deny} / {@code zdr}). Sem isto o RAG falhava calado (só busca lexical).
 */
public class EmbeddingSemProvedorException extends IllegalStateException {

  public static final String MENSAGEM =
      "modelo de embedding sem provedor compatível com a política de dados";

  private final String modelo;

  public EmbeddingSemProvedorException(String modelo) {
    super(MENSAGEM);
    this.modelo = modelo;
  }

  public String getModelo() {
    return modelo;
  }
}
