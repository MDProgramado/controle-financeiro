package com.controlefinanceiro.ai.tools;

import com.controlefinanceiro.ai.AiResponse;
import com.controlefinanceiro.ai.UsoIa;
import java.util.List;

/**
 * @param usos uso de IA feito pela própria ferramenta (ex.: embedding da busca RAG), somado aos
 *     usos da mensagem para o {@code ai_uso_diario}
 */
public record ResultadoFerramenta(
    String conteudo, List<AiResponse.AiCitacao> citacoes, List<UsoIa> usos) {

  public ResultadoFerramenta {
    usos = usos == null ? List.of() : List.copyOf(usos);
  }

  public ResultadoFerramenta(String conteudo, List<AiResponse.AiCitacao> citacoes) {
    this(conteudo, citacoes, List.of());
  }

  public ResultadoFerramenta(String conteudo) {
    this(conteudo, List.of());
  }
}
