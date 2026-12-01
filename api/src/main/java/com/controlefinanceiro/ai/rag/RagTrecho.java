package com.controlefinanceiro.ai.rag;

import java.util.Set;

/**
 * Trecho da base de conhecimento.
 *
 * @param tipo tipo da fonte no corpus (normativo, educacional, pesquisa, classico, tecnico,
 *     sintese, paper...); {@code null} em trechos antigos
 */
public record RagTrecho(
    String chunkId,
    String titulo,
    String organizacao,
    String vigencia,
    String dispositivo,
    String texto,
    String tipo) {

  /**
   * Tipos que ajudam a IA a responder, mas não são fonte para o usuário: a síntese interna do
   * projeto e os papers técnicos sobre RAG.
   */
  private static final Set<String> TIPOS_INTERNOS = Set.of("sintese", "paper");

  public RagTrecho(
      String chunkId,
      String titulo,
      String organizacao,
      String vigencia,
      String dispositivo,
      String texto) {
    this(chunkId, titulo, organizacao, vigencia, dispositivo, texto, null);
  }

  public String sourceId() {
    int indice = chunkId.indexOf("::");
    return indice < 0 ? chunkId : chunkId.substring(0, indice);
  }

  /** {@code false} para material interno (síntese do projeto, papers sobre RAG). */
  public boolean fonteParaUsuario() {
    return tipo == null || !TIPOS_INTERNOS.contains(tipo);
  }
}
