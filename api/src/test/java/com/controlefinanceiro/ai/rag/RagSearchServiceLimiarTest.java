package com.controlefinanceiro.ai.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Item 2.5: RAG com limiar mínimo de similaridade. */
class RagSearchServiceLimiarTest {

  private static RagTrecho trecho(String id) {
    return new RagTrecho(id + "::1", "t", "o", "v", "1", "texto " + id);
  }

  @Test
  @DisplayName("trecho abaixo do limiar é descartado; acima é mantido; limiar vai para o SQL")
  void descartaAbaixoDoLimiar() {
    EmbeddingClient embedding = mock(EmbeddingClient.class, org.mockito.Answers.CALLS_REAL_METHODS);
    when(embedding.embedir(any())).thenReturn(List.of(new float[] {0.1f}));
    RagChunkRepository repo = mock(RagChunkRepository.class);
    when(repo.buscarPorVetor(any(), anyInt(), anyDouble()))
        .thenReturn(
            List.of(
                new RagChunkRepository.TrechoPontuado(trecho("bom"), 0.81),
                new RagChunkRepository.TrechoPontuado(trecho("ruim"), 0.42)));
    when(repo.buscarPorTexto(anyString(), anyInt())).thenReturn(List.of());

    List<RagTrecho> r = new RagSearchService(embedding, repo, 0.60).buscar("juros", 5);

    assertThat(r).extracting(RagTrecho::chunkId).containsExactly("bom::1");
    verify(repo).buscarPorVetor(any(), eq(5), eq(0.60));
  }

  @Test
  @DisplayName("nada acima do limiar e nada na busca lexical: lista vazia")
  void semNadaRelevanteListaVazia() {
    EmbeddingClient embedding = mock(EmbeddingClient.class, org.mockito.Answers.CALLS_REAL_METHODS);
    when(embedding.embedir(any())).thenReturn(List.of(new float[] {0.1f}));
    RagChunkRepository repo = mock(RagChunkRepository.class);
    when(repo.buscarPorVetor(any(), anyInt(), anyDouble()))
        .thenReturn(List.of(new RagChunkRepository.TrechoPontuado(trecho("ruim"), 0.10)));
    when(repo.buscarPorTexto(anyString(), anyInt())).thenReturn(List.of());

    assertThat(new RagSearchService(embedding, repo, 0.60).buscar("receita de bolo", 5)).isEmpty();
  }

  @Test
  @DisplayName("DEBUG: similaridade de cada trecho vetorial, com o id e sem o texto do trecho")
  void logaSimilaridadeEmDebugSemTexto() {
    EmbeddingClient embedding = mock(EmbeddingClient.class, org.mockito.Answers.CALLS_REAL_METHODS);
    when(embedding.embedir(any())).thenReturn(List.of(new float[] {0.1f}));
    RagChunkRepository repo = mock(RagChunkRepository.class);
    when(repo.buscarPorVetor(any(), anyInt(), anyDouble()))
        .thenReturn(
            List.of(
                new RagChunkRepository.TrechoPontuado(trecho("bom"), 0.8125),
                new RagChunkRepository.TrechoPontuado(trecho("medio"), 0.6431)));
    when(repo.buscarPorTexto(anyString(), anyInt())).thenReturn(List.of());
    ch.qos.logback.classic.Logger logger =
        (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(RagSearchService.class);
    ch.qos.logback.classic.Level nivelAnterior = logger.getLevel();
    ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logs =
        new ch.qos.logback.core.read.ListAppender<>();
    logs.start();
    logger.addAppender(logs);
    logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
    try {
      new RagSearchService(embedding, repo, 0.60).buscar("juros do cartão", 5);
    } finally {
      logger.detachAppender(logs);
      logger.setLevel(nivelAnterior);
    }

    List<String> debug =
        logs.list.stream()
            .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.DEBUG)
            .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
            .toList();
    assertThat(debug)
        .anyMatch(m -> m.contains("bom::1") && m.contains("0.8125"))
        .anyMatch(m -> m.contains("medio::1") && m.contains("0.6431"))
        .noneMatch(m -> m.contains("texto bom") || m.contains("juros do cartão"));
  }

  @Test
  @DisplayName("busca lexical continua somando resultados")
  void lexicalSoma() {
    EmbeddingClient embedding = mock(EmbeddingClient.class, org.mockito.Answers.CALLS_REAL_METHODS);
    when(embedding.embedir(any())).thenReturn(List.of(new float[] {0.1f}));
    RagChunkRepository repo = mock(RagChunkRepository.class);
    when(repo.buscarPorVetor(any(), anyInt(), anyDouble())).thenReturn(List.of());
    when(repo.buscarPorTexto(anyString(), anyInt())).thenReturn(List.of(trecho("lex")));

    assertThat(new RagSearchService(embedding, repo, 0.60).buscar("cdc", 5))
        .extracting(RagTrecho::chunkId)
        .containsExactly("lex::1");
  }
}
