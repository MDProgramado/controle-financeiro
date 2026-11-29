package com.controlefinanceiro.ai.rag;

import com.controlefinanceiro.ai.UsoIa;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class RagSearchService {

  private static final Logger LOG = LoggerFactory.getLogger(RagSearchService.class);

  private final EmbeddingClient embeddingClient;
  private final RagChunkRepository repository;
  private final double similaridadeMinima;
  private final RagIngestaoEstado estado;

  /** Trechos encontrados e o uso (tokens/custo) do embedding da consulta. */
  public record ResultadoBusca(List<RagTrecho> trechos, List<UsoIa> usos) {}

  @Autowired
  public RagSearchService(
      EmbeddingClient embeddingClient,
      RagChunkRepository repository,
      @Value("${ai.rag.similaridade-minima:0.60}") double similaridadeMinima,
      RagIngestaoEstado estado) {
    this.embeddingClient = embeddingClient;
    this.repository = repository;
    this.similaridadeMinima = similaridadeMinima;
    this.estado = estado == null ? new RagIngestaoEstado() : estado;
  }

  public RagSearchService(
      EmbeddingClient embeddingClient, RagChunkRepository repository, double similaridadeMinima) {
    this(embeddingClient, repository, similaridadeMinima, null);
  }

  public RagSearchService(EmbeddingClient embeddingClient, RagChunkRepository repository) {
    this(embeddingClient, repository, 0.60);
  }

  public List<RagTrecho> buscar(String consulta, int topK) {
    return buscarComUso(consulta, topK).trechos();
  }

  public ResultadoBusca buscarComUso(String consulta, int topK) {
    if (consulta == null || consulta.isBlank()) {
      return new ResultadoBusca(List.of(), List.of());
    }
    int limite = Math.max(1, Math.min(topK, 10));
    Map<String, RagTrecho> encontrados = new LinkedHashMap<>();
    List<UsoIa> usos = new ArrayList<>();

    try {
      EmbeddingClient.ResultadoEmbedding embedding =
          embeddingClient.embedirComUso(List.of(consulta));
      List<float[]> vetores = embedding == null ? null : embedding.vetores();
      if (embedding != null && embedding.usos() != null) {
        usos.addAll(embedding.usos());
      }
      estado.limparAlertaEmbedding();
      if (vetores != null && !vetores.isEmpty() && vetores.get(0) != null) {
        for (RagChunkRepository.TrechoPontuado p :
            repository.buscarPorVetor(vetores.get(0), limite, similaridadeMinima)) {
          // Calibração do limiar (ai.rag.similaridade-minima): só id e similaridade, nunca o
          // texto do trecho nem a pergunta.
          LOG.debug(
              "RAG vetorial: trecho {} similaridade={} (limiar {})",
              p.trecho().chunkId(),
              String.format(java.util.Locale.ROOT, "%.4f", p.similaridade()),
              similaridadeMinima);
          // Filtro também em memória (defesa em profundidade, caso o SQL mude).
          if (p.similaridade() >= similaridadeMinima) {
            encontrados.putIfAbsent(p.trecho().chunkId(), p.trecho());
          }
        }
      }
    } catch (EmbeddingSemProvedorException e) {
      // Erro de configuração, não instabilidade: precisa aparecer (log ERROR + status do RAG).
      LOG.error(
          "Busca vetorial do RAG desativada: {} (modelo {}). Usando só busca lexical.",
          EmbeddingSemProvedorException.MENSAGEM,
          e.getModelo());
      estado.registrarAlertaEmbedding(EmbeddingSemProvedorException.MENSAGEM);
    } catch (RuntimeException e) {
      LOG.warn(
          "Busca vetorial indisponível; usando apenas busca lexical: {}",
          com.controlefinanceiro.common.LogRedacao.mensagem(e));
    }

    for (RagTrecho trecho : repository.buscarPorTexto(consulta, limite)) {
      encontrados.putIfAbsent(trecho.chunkId(), trecho);
    }

    return new ResultadoBusca(
        new ArrayList<>(encontrados.values()).stream().limit(limite).toList(), usos);
  }
}
