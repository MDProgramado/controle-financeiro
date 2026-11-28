package com.controlefinanceiro.ai.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.controlefinanceiro.ai.UsoIa;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.yaml.snakeyaml.Yaml;

/** Item 4: política de dados dos embeddings, erro claro sem provedor e uso na mensagem. */
class RagEmbeddingPoliticaTest {

  private static final String MSG = EmbeddingSemProvedorException.MENSAGEM;

  @TempDir Path tempDir;

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

  @BeforeEach
  void capturarLogs() {
    logs.start();
    ((Logger) LoggerFactory.getLogger("com.controlefinanceiro.ai.rag")).addAppender(logs);
  }

  @AfterEach
  void soltarLogs() {
    ((Logger) LoggerFactory.getLogger("com.controlefinanceiro.ai.rag")).detachAppender(logs);
  }

  private List<String> errosLogados() {
    return logs.list.stream()
        .filter(e -> e.getLevel() == Level.ERROR)
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  private static OpenRouterEmbeddingClient clienteRespondendo(HttpStatus status, String corpo) {
    RestClient.Builder builder = RestClient.builder().baseUrl("https://openrouter.test/api/v1");
    MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
    servidor
        .expect(requestTo("https://openrouter.test/api/v1/embeddings"))
        .andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body(corpo));
    return new OpenRouterEmbeddingClient("m/emb", builder.build(), "deny", true);
  }

  @Test
  @DisplayName("zdr do embedding tem chave própria: ai.openrouter.embedding-zdr, padrão true")
  @SuppressWarnings("unchecked")
  void embeddingZdrConfiguravelSeparado() throws Exception {
    Constructor<?> construtor =
        Arrays.stream(OpenRouterEmbeddingClient.class.getConstructors())
            .filter(c -> c.isAnnotationPresent(Autowired.class))
            .findFirst()
            .orElseThrow();
    List<String> chaves =
        Arrays.stream(construtor.getParameters())
            .map(p -> p.getAnnotation(Value.class))
            .filter(v -> v != null)
            .map(Value::value)
            .toList();
    assertThat(chaves).contains("${ai.openrouter.embedding-zdr:true}");
    assertThat(chaves).doesNotContain("${ai.openrouter.zdr:true}");

    Map<String, Object> raiz;
    try (InputStream in = getClass().getResourceAsStream("/application.yml")) {
      raiz = new Yaml().load(in);
    }
    Map<String, Object> openrouter =
        (Map<String, Object>) ((Map<String, Object>) raiz.get("ai")).get("openrouter");
    assertThat(String.valueOf(openrouter.get("embedding-zdr"))).endsWith(":true}");
  }

  @Test
  @DisplayName("404/400 'no endpoints'/provider no /embeddings vira erro claro de política")
  void semProvedorViraErroClaro() {
    assertThatThrownBy(
            () ->
                clienteRespondendo(
                        HttpStatus.NOT_FOUND,
                        "{\"error\":{\"message\":\"No endpoints found matching your data policy\"}}")
                    .embedir(List.of("x")))
        .isInstanceOf(EmbeddingSemProvedorException.class)
        .hasMessage(MSG);
    assertThatThrownBy(
            () ->
                clienteRespondendo(
                        HttpStatus.BAD_REQUEST,
                        "{\"error\":{\"message\":\"No allowed providers are available\"}}")
                    .embedir(List.of("x")))
        .isInstanceOf(EmbeddingSemProvedorException.class);
    // 404 comum (sem menção a provedor/política) não é confundido.
    assertThatThrownBy(
            () ->
                clienteRespondendo(HttpStatus.NOT_FOUND, "{\"error\":{\"message\":\"Not found\"}}")
                    .embedir(List.of("x")))
        .isNotInstanceOf(EmbeddingSemProvedorException.class);
  }

  @Test
  @DisplayName("ingestão sem provedor compatível: ERROR claro no log e no estado")
  void ingestaoSemProvedorLogaErroEMarcaEstado() throws Exception {
    Path corpus = tempDir.resolve("corpus.jsonl");
    Files.writeString(corpus, "{\"chunk_id\":\"a::1\",\"source_id\":\"a\",\"texto\":\"t\"}\n");
    EmbeddingClient embedding = mock(EmbeddingClient.class);
    when(embedding.embedir(anyList())).thenThrow(new EmbeddingSemProvedorException("m/emb"));
    RagIngestaoEstado estado = new RagIngestaoEstado();
    RagIngestionService service =
        new RagIngestionService(embedding, mock(RagChunkRepository.class), 64, estado);

    assertThatThrownBy(() -> service.ingestirSync(corpus.toString()))
        .isInstanceOf(EmbeddingSemProvedorException.class);

    assertThat(estado.status().erro()).isEqualTo(MSG);
    assertThat(estado.alertaEmbedding()).isEqualTo(MSG);
    assertThat(errosLogados()).anyMatch(m -> m.contains(MSG) && m.contains("m/emb"));
  }

  @Test
  @DisplayName("busca sem provedor compatível: ERROR, alerta no status e fallback lexical")
  void buscaSemProvedorAlertaNoStatus() {
    EmbeddingClient embedding = mock(EmbeddingClient.class);
    when(embedding.embedirComUso(anyList())).thenThrow(new EmbeddingSemProvedorException("m/emb"));
    RagChunkRepository repo = mock(RagChunkRepository.class);
    RagTrecho lexical = new RagTrecho("lex::1", "t", "o", "v", "1", "texto");
    when(repo.buscarPorTexto(anyString(), anyInt())).thenReturn(List.of(lexical));
    RagIngestaoEstado estado = new RagIngestaoEstado();

    List<RagTrecho> r = new RagSearchService(embedding, repo, 0.60, estado).buscar("juros", 3);

    assertThat(r).containsExactly(lexical);
    assertThat(errosLogados()).anyMatch(m -> m.contains(MSG));
    RagController controller = new RagController(null, repo, "caminho", estado);
    assertThat(controller.status().getBody()).containsEntry("alertaEmbedding", MSG);
  }

  @Test
  @DisplayName("embedding bem-sucedido limpa o alerta e devolve o uso para a mensagem")
  void buscaDevolveUsoDoEmbedding() {
    UsoIa uso = new UsoIa("embedding", "m/emb", 8, 0, new BigDecimal("0.0000016"), 1);
    EmbeddingClient embedding = mock(EmbeddingClient.class);
    when(embedding.embedirComUso(anyList()))
        .thenReturn(
            new EmbeddingClient.ResultadoEmbedding(List.of(new float[] {0.1f}), List.of(uso)));
    RagChunkRepository repo = mock(RagChunkRepository.class);
    when(repo.buscarPorVetor(any(), anyInt(), anyDouble())).thenReturn(List.of());
    when(repo.buscarPorTexto(anyString(), anyInt())).thenReturn(List.of());
    RagIngestaoEstado estado = new RagIngestaoEstado();
    estado.registrarAlertaEmbedding(MSG);

    RagSearchService.ResultadoBusca r =
        new RagSearchService(embedding, repo, 0.60, estado).buscarComUso("juros", 3);

    assertThat(r.usos()).containsExactly(uso);
    assertThat(estado.alertaEmbedding()).isNull();
  }

  @Test
  @DisplayName("cliente OpenRouter devolve o usage do /embeddings em embedirComUso")
  void clienteDevolveUso() {
    RestClient.Builder builder = RestClient.builder().baseUrl("https://openrouter.test/api/v1");
    MockRestServiceServer.bindTo(builder)
        .build()
        .expect(requestTo("https://openrouter.test/api/v1/embeddings"))
        .andRespond(
            withSuccess(
                "{\"data\":[{\"embedding\":[0.1]}],\"usage\":{\"prompt_tokens\":8,\"cost\":0.5}}",
                MediaType.APPLICATION_JSON));

    EmbeddingClient.ResultadoEmbedding r =
        new OpenRouterEmbeddingClient("m/emb", builder.build(), "deny", true)
            .embedirComUso(List.of("x"));

    assertThat(r.vetores()).hasSize(1);
    assertThat(r.usos())
        .singleElement()
        .satisfies(
            u -> {
              assertThat(u.operacao()).isEqualTo("embedding");
              assertThat(u.tokensEntrada()).isEqualTo(8);
              assertThat(u.custoUsd()).isEqualByComparingTo("0.5");
            });
  }
}
