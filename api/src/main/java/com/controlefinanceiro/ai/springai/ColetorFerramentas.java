package com.controlefinanceiro.ai.springai;

import com.controlefinanceiro.ai.AiResponse;
import com.controlefinanceiro.ai.UsoIa;
import java.util.ArrayList;
import java.util.List;

/**
 * Acumula, ao longo de UMA mensagem do chat, o que as ferramentas produzem além do texto devolvido
 * ao modelo: citações da base de conhecimento (vão para {@code AiResponse.citacoes}) e uso de IA
 * feito pela própria ferramenta (embedding da busca RAG, que vai para o {@code ai_uso_diario}).
 * Viaja no {@code ToolContext}.
 */
public final class ColetorFerramentas {

  private final List<AiResponse.AiCitacao> citacoes = new ArrayList<>();
  private final List<UsoIa> usos = new ArrayList<>();

  synchronized void registrar(List<AiResponse.AiCitacao> novasCitacoes, List<UsoIa> novosUsos) {
    if (novasCitacoes != null && !novasCitacoes.isEmpty()) {
      // Mesma regra do motor legado: vale a última consulta que trouxe fontes.
      citacoes.clear();
      citacoes.addAll(novasCitacoes);
    }
    if (novosUsos != null) {
      usos.addAll(novosUsos);
    }
  }

  public synchronized List<AiResponse.AiCitacao> citacoes() {
    return List.copyOf(citacoes);
  }

  public synchronized List<UsoIa> usos() {
    return List.copyOf(usos);
  }
}
