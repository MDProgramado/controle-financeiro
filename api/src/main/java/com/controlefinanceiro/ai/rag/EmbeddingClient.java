package com.controlefinanceiro.ai.rag;

import com.controlefinanceiro.ai.UsoIa;
import java.util.List;

public interface EmbeddingClient {

  List<float[]> embedir(List<String> textos);

  /**
   * Como {@link #embedir}, devolvendo também o uso (tokens/custo) para entrar no {@code
   * ai_uso_diario} da mensagem que originou a busca. Padrão: sem uso conhecido.
   */
  default ResultadoEmbedding embedirComUso(List<String> textos) {
    return new ResultadoEmbedding(embedir(textos), List.of());
  }

  record ResultadoEmbedding(List<float[]> vetores, List<UsoIa> usos) {}
}
