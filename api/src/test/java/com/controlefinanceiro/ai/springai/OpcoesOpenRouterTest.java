package com.controlefinanceiro.ai.springai;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Fase 2: as opções por chamada montadas por {@link OpcoesOpenRouter} chegam ao corpo HTTP da
 * requisição do OpenAiChatModel (SDK oficial da OpenAI), inclusive a política de dados (provider) e
 * o reasoning da OpenRouter via extraBody. Servidor HTTP local, sem rede.
 */
class OpcoesOpenRouterTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String RESPOSTA =
      "{\"id\":\"x\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"modelo/a\","
          + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"ok\"},"
          + "\"finish_reason\":\"stop\"}],"
          + "\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":1,\"total_tokens\":4}}";

  private final List<String> corpos = new CopyOnWriteArrayList<>();
  private HttpServer servidor;
  private OpenAiChatModel chatModel;

  @BeforeEach
  void subir() throws IOException {
    servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    servidor.createContext(
        "/",
        troca -> {
          corpos.add(new String(troca.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          byte[] corpo = RESPOSTA.getBytes(StandardCharsets.UTF_8);
          troca.getResponseHeaders().add("Content-Type", "application/json");
          troca.sendResponseHeaders(200, corpo.length);
          troca.getResponseBody().write(corpo);
          troca.close();
        });
    servidor.start();
    // Mesmo caminho da autoconfiguração: o modelo cria o cliente do SDK a partir das opções.
    chatModel =
        OpenAiChatModel.builder()
            .options(
                OpenAiChatOptions.builder()
                    .baseUrl("http://127.0.0.1:" + servidor.getAddress().getPort() + "/api/v1")
                    .apiKey("chave-de-teste")
                    .maxRetries(0)
                    .build())
            .build();
  }

  @AfterEach
  void derrubar() {
    servidor.stop(0);
  }

  private JsonNode enviar(OpenAiChatOptions opcoes) {
    ChatResponse resposta = chatModel.call(new Prompt(List.of(new UserMessage("oi")), opcoes));
    assertThat(resposta.getResult().getOutput().getText()).isEqualTo("ok");
    return JSON.readTree(corpos.get(corpos.size() - 1));
  }

  @Test
  @DisplayName("chat: model, temperature, max_tokens, provider (data_collection/zdr) e reasoning")
  void opcoesDoChatChegamAoCorpo() {
    OpcoesOpenRouter opcoes = new OpcoesOpenRouter(0.2, 2000, 0.0, 8000, "deny", true);

    JsonNode corpo = enviar(opcoes.paraChat("modelo/a"));

    assertThat(corpo.path("model").asString()).isEqualTo("modelo/a");
    assertThat(corpo.path("temperature").asDouble()).isEqualTo(0.2);
    assertThat(corpo.path("max_tokens").asInt()).isEqualTo(2000);
    assertThat(corpo.path("provider").path("data_collection").asString()).isEqualTo("deny");
    assertThat(corpo.path("provider").path("zdr").asBoolean()).isTrue();
    assertThat(corpo.path("reasoning").path("effort").asString()).isEqualTo("low");
    assertThat(corpo.path("reasoning").path("exclude").asBoolean()).isTrue();
  }

  @Test
  @DisplayName("extração: temperatura e max tokens próprios; mesma política de dados")
  void opcoesDaExtracaoChegamAoCorpo() {
    OpcoesOpenRouter opcoes = new OpcoesOpenRouter(0.2, 2000, 0.0, 8000, "deny", false);

    JsonNode corpo = enviar(opcoes.paraExtracao("modelo/b"));

    assertThat(corpo.path("model").asString()).isEqualTo("modelo/b");
    assertThat(corpo.path("temperature").asDouble()).isEqualTo(0.0);
    assertThat(corpo.path("max_tokens").asInt()).isEqualTo(8000);
    assertThat(corpo.path("provider").path("data_collection").asString()).isEqualTo("deny");
    assertThat(corpo.path("provider").path("zdr").asBoolean()).isFalse();
  }
}
