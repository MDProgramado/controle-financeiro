package com.controlefinanceiro.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.controlefinanceiro.ai.rag.EmbeddingSemProvedorException;
import com.controlefinanceiro.ai.rag.OpenRouterEmbeddingClientsTeste;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * O RestClient da OpenRouter precisa expor o corpo das respostas de erro: é nele que a OpenRouter
 * explica o 400/404 ("No endpoints found matching your data policy"). Servidor HTTP local de
 * verdade (o MockRestServiceServer pula a request factory e não pegaria o problema).
 */
class OpenRouterHttpTest {

  private static final String SEM_PROVEDOR =
      "{\"error\":{\"message\":\"No endpoints found matching your data policy\",\"code\":404}}";
  private static final String CHAT_OK =
      "{\"model\":\"modelo/b\",\"choices\":[{\"message\":{\"content\":\"CONSULTA|ok\"},"
          + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":2}}";

  /** Respostas enfileiradas: status, corpo e atraso (ms). */
  private record Resposta(int status, String corpo, long atrasoMs) {}

  private final Deque<Resposta> respostas = new ConcurrentLinkedDeque<>();
  private final List<String> caminhos = new ArrayList<>();
  private HttpServer servidor;
  private String baseUrl;

  @BeforeEach
  void subir() throws IOException {
    servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    servidor.createContext("/", this::responder);
    servidor.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
    servidor.start();
    baseUrl = "http://127.0.0.1:" + servidor.getAddress().getPort() + "/api/v1";
  }

  @AfterEach
  void derrubar() {
    servidor.stop(0);
  }

  private void responder(HttpExchange troca) throws IOException {
    synchronized (caminhos) {
      caminhos.add(troca.getRequestURI().getPath());
    }
    troca.getRequestBody().readAllBytes();
    Resposta r = respostas.poll();
    if (r == null) {
      r = new Resposta(500, "{\"error\":{\"message\":\"sem resposta enfileirada\"}}", 0);
    }
    try {
      Thread.sleep(r.atrasoMs());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    byte[] corpo = r.corpo().getBytes(StandardCharsets.UTF_8);
    troca.getResponseHeaders().add("Content-Type", "application/json");
    // Tamanho 0 = Transfer-Encoding: chunked, como a OpenRouter responde.
    troca.sendResponseHeaders(r.status(), 0);
    troca.getResponseBody().write(corpo);
    troca.close();
  }

  private RestClient cliente(int readTimeoutMs) {
    return OpenRouterHttp.criar(baseUrl, "chave-de-teste", 2000, readTimeoutMs);
  }

  @Test
  @DisplayName("400 e 401: o corpo do erro chega na exceção")
  void corpoDoErroDisponivel() {
    for (int status : new int[] {400, 401}) {
      respostas.add(new Resposta(status, "{\"error\":{\"message\":\"motivo " + status + "\"}}", 0));
      assertThatThrownBy(
              () ->
                  cliente(2000)
                      .post()
                      .uri("/embeddings")
                      .body(Map.of("input", List.of("x")))
                      .retrieve()
                      .body(String.class))
          .isInstanceOf(RestClientResponseException.class)
          .satisfies(
              e ->
                  assertThat(((RestClientResponseException) e).getResponseBodyAsString())
                      .contains("motivo " + status));
    }
  }

  @Test
  @DisplayName("chat: 400 'sem provedor compatível' avança na cascata para o próximo modelo")
  void chatSemProvedorAvancaNaCascata() {
    respostas.add(new Resposta(400, SEM_PROVEDOR, 0));
    respostas.add(new Resposta(200, CHAT_OK, 0));
    AiClient aiClient = new AiClient(List.of("modelo/a", "modelo/b"), List.of(), cliente(2000));

    String conteudo =
        aiClient.completar(
            List.of(Map.of("role", "user", "content", "oi")), System.nanoTime() + 10_000_000_000L);

    assertThat(conteudo).isEqualTo("CONSULTA|ok");
    assertThat(caminhos).containsExactly("/api/v1/chat/completions", "/api/v1/chat/completions");
  }

  @Test
  @DisplayName("embeddings: 404 'sem provedor compatível' vira EmbeddingSemProvedorException")
  void embeddingSemProvedorDetectado() {
    respostas.add(new Resposta(404, SEM_PROVEDOR, 0));

    assertThatThrownBy(
            () ->
                OpenRouterEmbeddingClientsTeste.cliente("m/emb", cliente(2000))
                    .embedir(List.of("x")))
        .isInstanceOf(EmbeddingSemProvedorException.class);
  }

  @Test
  @DisplayName("read timeout continua valendo e vira ResourceAccessException")
  void readTimeout() {
    respostas.add(new Resposta(200, CHAT_OK, 2000));
    respostas.add(new Resposta(200, CHAT_OK, 2000));

    long inicio = System.nanoTime();
    assertThatThrownBy(
            () ->
                cliente(300)
                    .post()
                    .uri("/chat/completions")
                    .body(Map.of("model", "m"))
                    .retrieve()
                    .body(String.class))
        .isInstanceOf(ResourceAccessException.class);
    long decorridoMs = (System.nanoTime() - inicio) / 1_000_000;

    // Sem reenvio silencioso do POST (o HttpURLConnection reenvia: custo e espera em dobro).
    assertThat(caminhos).as("requisições enviadas").hasSize(1);
    assertThat(decorridoMs).as("o timeout de 300 ms precisa valer").isLessThan(1500);
  }
}
