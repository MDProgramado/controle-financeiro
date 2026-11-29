package com.controlefinanceiro.ai.springai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.controlefinanceiro.ai.AiClientsTeste;
import com.controlefinanceiro.ai.AiUsoService;
import com.controlefinanceiro.ai.UsoIa;
import com.controlefinanceiro.common.ServicoIaIndisponivelException;
import com.controlefinanceiro.importacao.IaExtracaoService;
import com.openai.core.http.Headers;
import com.openai.errors.RateLimitException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Fase 5: os cenários do IaExtracaoServiceTest rodados NOS DOIS MOTORES, cada um com a sua cascata
 * real: legado (AiClient real + MockRestServiceServer) e spring-ai (ExtracaoSpringAi + ChatClient
 * real + ChatModel falso). O resultado precisa ser o mesmo.
 */
class ExtracaoDoisMotoresTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final List<String> MODELOS = List.of("m/a", "m/b");

  /** Um passo da conversa com a OpenRouter: conteúdo devolvido ou status HTTP de erro. */
  record Passo(String modelo, String conteudo, int status) {
    static Passo ok(String modelo, String conteudo) {
      return new Passo(modelo, conteudo, 200);
    }

    static Passo erro(String modelo, int status) {
      return new Passo(modelo, null, status);
    }
  }

  /** Motor sob teste: recebe os passos e expõe o que foi enviado. */
  interface Motor {
    IaExtracaoService.ResultadoExtracao extrair(String texto, List<Passo> passos);

    List<String> modelosChamados();

    List<Double> temperaturas();

    List<Integer> maxTokens();

    void usoService(AiUsoService uso);
  }

  static Stream<Arguments> motores() {
    return Stream.of(Arguments.of("legado"), Arguments.of("spring-ai"));
  }

  private static Motor motor(String nome) {
    return "legado".equals(nome) ? new MotorLegadoReal() : new MotorSpringAiReal();
  }

  // ---------------------------------------------------------------- legado
  static final class MotorLegadoReal implements Motor {
    final List<JsonNode> corpos = new ArrayList<>();
    AiUsoService uso;

    @Override
    public IaExtracaoService.ResultadoExtracao extrair(String texto, List<Passo> passos) {
      RestClient.Builder builder = RestClient.builder().baseUrl("https://openrouter.test/api/v1");
      MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
      for (Passo p : passos) {
        var expectativa =
            servidor
                .expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andExpect(
                    r ->
                        corpos.add(
                            JSON.readTree(
                                ((MockClientHttpRequest) r)
                                    .getBodyAsString(StandardCharsets.UTF_8))));
        if (p.status() == 200) {
          expectativa.andRespond(withSuccess(corpo(p), MediaType.APPLICATION_JSON));
        } else {
          expectativa.andRespond(
              withStatus(HttpStatus.valueOf(p.status()))
                  .contentType(MediaType.APPLICATION_JSON)
                  .body("{\"error\":{\"message\":\"erro " + p.status() + "\"}}"));
        }
      }
      IaExtracaoService servico =
          new IaExtracaoService(
              AiClientsTeste.comRestClient(MODELOS, List.of(), builder.build()),
              String.join(",", MODELOS),
              "m/a",
              0.0,
              8000,
              3,
              1L);
      if (uso != null) {
        servico.setUsoService(uso);
      }
      return servico.extrair(texto, List.of("Alimentação", "Lazer"), "1", 7L);
    }

    private static String corpo(Passo p) {
      return JSON.writeValueAsString(
          Map.of(
              "model",
              p.modelo(),
              "choices",
              List.of(Map.of("message", Map.of("content", p.conteudo()), "finish_reason", "stop")),
              "usage",
              Map.of("prompt_tokens", 100, "completion_tokens", 20, "cost", 0.001)));
    }

    @Override
    public List<String> modelosChamados() {
      return corpos.stream().map(c -> c.path("model").asString()).toList();
    }

    @Override
    public List<Double> temperaturas() {
      return corpos.stream().map(c -> c.path("temperature").asDouble()).toList();
    }

    @Override
    public List<Integer> maxTokens() {
      return corpos.stream().map(c -> c.path("max_tokens").asInt()).toList();
    }

    @Override
    public void usoService(AiUsoService uso) {
      this.uso = uso;
    }
  }

  // ---------------------------------------------------------------- spring-ai
  static final class MotorSpringAiReal implements Motor {
    final List<Prompt> prompts = new ArrayList<>();
    AiUsoService uso;

    @Override
    public IaExtracaoService.ResultadoExtracao extrair(String texto, List<Passo> passos) {
      Deque<Passo> fila = new ArrayDeque<>(passos);
      ChatModel modelo =
          prompt -> {
            prompts.add(prompt);
            Passo p = fila.poll();
            if (p == null) {
              throw new IllegalStateException("chamada inesperada");
            }
            if (p.status() == 429) {
              throw RateLimitException.builder().headers(Headers.builder().build()).build();
            }
            if (p.status() != 200) {
              throw new IllegalStateException("status não simulado: " + p.status());
            }
            return ChatResponse.builder()
                .generations(
                    List.of(
                        new Generation(AssistantMessage.builder().content(p.conteudo()).build())))
                .metadata(
                    ChatResponseMetadata.builder()
                        .model(p.modelo())
                        .usage(new DefaultUsage(100, 20, 120, Map.of("cost", 0.001)))
                        .build())
                .build();
          };
      ChatClient cliente = ChatClient.builder(modelo).build();
      ExtracaoSpringAi chamador =
          new ExtracaoSpringAi(
              () -> cliente,
              List::of,
              new OpcoesOpenRouter(0.2, 2000, 0.0, 8000, "deny", true),
              new PrecosIa(new MockEnvironment()),
              25_000);
      IaExtracaoService servico =
          new IaExtracaoService(null, String.join(",", MODELOS), "m/a", 0.0, 8000, 3, 1L);
      if (uso != null) {
        servico.setUsoService(uso);
      }
      return servico.extrair(texto, List.of("Alimentação", "Lazer"), "1", 7L, chamador);
    }

    @Override
    public List<String> modelosChamados() {
      return prompts.stream().map(p -> p.getOptions().getModel()).toList();
    }

    @Override
    public List<Double> temperaturas() {
      return prompts.stream().map(p -> p.getOptions().getTemperature()).toList();
    }

    @Override
    public List<Integer> maxTokens() {
      return prompts.stream().map(p -> p.getOptions().getMaxTokens()).toList();
    }

    @Override
    public void usoService(AiUsoService uso) {
      this.uso = uso;
    }
  }

  private static String item(String data, String valor, String tipo, String categoria) {
    return "{\"data\":\""
        + data
        + "\",\"descricao\":\"Compra\",\"valor\":\""
        + valor
        + "\",\"tipo\":\""
        + tipo
        + "\",\"categoria\":\""
        + categoria
        + "\",\"origem\":\"CARTAO\"}";
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("motores")
  @DisplayName("cercas + valor BR + item inválido: válidos, rejeitado com motivo e fatura")
  void conteudoValidadoCampoACampo(String nome) {
    Motor motor = motor(nome);
    String conteudo =
        "```json\n{\"itens\":["
            + item("2026-11-10", "1.234,56", "A_PAGAR", "Alimentação")
            + ","
            + item("2026-11-11", "0", "A_PAGAR", "Lazer")
            + ","
            + item("11/11/2026", "10.00", "A_PAGAR", "Lazer")
            + "],\"fatura\":{\"total\":\"1234.56\",\"vencimento\":\"2026-12-05\","
            + "\"mesReferencia\":\"2026-11-01\"}}\n```";

    IaExtracaoService.ResultadoExtracao r =
        motor.extrair("texto do extrato", List.of(Passo.ok("m/a", conteudo)));

    assertThat(r.itens()).hasSize(1);
    assertThat(r.itens().get(0).valor()).isEqualByComparingTo(new BigDecimal("1234.56"));
    assertThat(r.rejeitados())
        .extracting(IaExtracaoService.ItemRejeitado::motivo)
        .containsExactlyInAnyOrder("VALOR_INVALIDO", "DATA_INVALIDA");
    assertThat(r.fatura().total()).isEqualByComparingTo("1234.56");
    assertThat(r.modeloUsado()).isEqualTo("m/a");
    assertThat(r.degradado()).isFalse();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("motores")
  @DisplayName("temperatura 0 e max tokens 8000 em toda chamada")
  void temperaturaZeroEMaxTokens(String nome) {
    Motor motor = motor(nome);

    motor.extrair("texto", List.of(Passo.ok("m/a", "{\"itens\":[]}")));

    assertThat(motor.temperaturas()).containsExactly(0.0);
    assertThat(motor.maxTokens()).containsExactly(8000);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("motores")
  @DisplayName("texto acima de ~25k caracteres: 2 chunks, 2 chamadas, itens mesclados")
  void chunks(String nome) {
    Motor motor = motor(nome);
    String texto = ("linha de extrato com dados\n").repeat(1500); // ~40k caracteres = 2 chunks
    String um = "{\"itens\":[" + item("2026-11-10", "10.00", "RECEITA", "Lazer") + "]}";

    IaExtracaoService.ResultadoExtracao r =
        motor.extrair(texto, List.of(Passo.ok("m/a", um), Passo.ok("m/a", um)));

    assertThat(r.itens()).hasSize(2);
    assertThat(motor.modelosChamados()).hasSize(2);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("motores")
  @DisplayName("conteúdo que não é JSON avança de modelo (sem repetir o mesmo): degradado")
  void jsonInvalidoAvanca(String nome) {
    Motor motor = motor(nome);

    IaExtracaoService.ResultadoExtracao r =
        motor.extrair(
            "texto",
            List.of(Passo.ok("m/a", "não consegui ler"), Passo.ok("m/b", "{\"itens\":[]}")));

    assertThat(motor.modelosChamados()).containsExactly("m/a", "m/b");
    assertThat(r.modeloUsado()).isEqualTo("m/b");
    assertThat(r.degradado()).isTrue();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("motores")
  @DisplayName("429 repete o mesmo modelo (backoff) e depois responde")
  void rateLimitRepeteMesmoModelo(String nome) {
    Motor motor = motor(nome);

    IaExtracaoService.ResultadoExtracao r =
        motor.extrair("texto", List.of(Passo.erro("m/a", 429), Passo.ok("m/a", "{\"itens\":[]}")));

    assertThat(motor.modelosChamados()).containsExactly("m/a", "m/a");
    assertThat(r.modeloUsado()).isEqualTo("m/a");
    assertThat(r.degradado()).isFalse();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("motores")
  @DisplayName("nenhum modelo devolve JSON: IA indisponível (mesma exceção)")
  void tudoFalha(String nome) {
    Motor motor = motor(nome);

    assertThatThrownBy(
            () ->
                motor.extrair(
                    "texto", List.of(Passo.ok("m/a", "nada"), Passo.ok("m/b", "nada também"))))
        .isInstanceOf(ServicoIaIndisponivelException.class);
    assertThat(motor.modelosChamados()).containsExactly("m/a", "m/b");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("motores")
  @DisplayName("uso da extração registrado para empresa/usuário (operacao=extracao, custo)")
  @SuppressWarnings("unchecked")
  void registraUso(String nome) {
    Motor motor = motor(nome);
    AiUsoService uso = mock(AiUsoService.class);
    motor.usoService(uso);

    motor.extrair("texto", List.of(Passo.ok("m/a", "{\"itens\":[]}")));

    ArgumentCaptor<List<UsoIa>> usos = ArgumentCaptor.forClass(List.class);
    verify(uso).registrar(eq(1L), eq(7L), usos.capture());
    assertThat(usos.getValue())
        .singleElement()
        .satisfies(
            u -> {
              assertThat(u.operacao()).isEqualTo("extracao");
              assertThat(u.tokensEntrada()).isEqualTo(100);
              assertThat(u.tokensSaida()).isEqualTo(20);
              assertThat(u.custoUsd()).isEqualByComparingTo("0.001");
            });
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("motores")
  @DisplayName("texto em branco não chama a IA")
  void textoEmBranco(String nome) {
    Motor motor = motor(nome);

    IaExtracaoService.ResultadoExtracao r = motor.extrair("   ", List.of());

    assertThat(motor.modelosChamados()).isEmpty();
    assertThat(r.rejeitados())
        .extracting(IaExtracaoService.ItemRejeitado::motivo)
        .containsExactly("TEXTO_VAZIO");
  }
}
