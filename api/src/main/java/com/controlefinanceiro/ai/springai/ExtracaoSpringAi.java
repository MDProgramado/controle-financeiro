package com.controlefinanceiro.ai.springai;

import com.controlefinanceiro.ai.AiClient;
import com.controlefinanceiro.ai.UsoIa;
import com.controlefinanceiro.common.ServicoIaIndisponivelException;
import com.controlefinanceiro.importacao.IaExtracaoService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Chamada de extração de PDF pelo motor Spring AI ({@link IaExtracaoService.ChamadorExtracao}), com
 * a MESMA cascata do legado ({@code AiClient.completarComCascata}):
 *
 * <ul>
 *   <li>{@code ai.openrouter.modelos-extracao} e, por último, a reserva ({@code degradado});
 *   <li>até {@code tentativas} por modelo, com backoff exponencial (ou {@code Retry-After}) em 402,
 *       429, 5xx e timeout;
 *   <li>avança de modelo em "sem provedor compatível", outros status e conteúdo que não é JSON (com
 *       temperatura 0 o mesmo prompt repete o erro);
 *   <li>nada respondeu: {@link ServicoIaIndisponivelException}, como no legado.
 * </ul>
 *
 * Temperatura e max tokens vêm do {@code IaExtracaoService}; a política de dados (provider/ZDR) e o
 * reasoning, do {@link OpcoesOpenRouter}. O system prompt é o do legado mais o JSON Schema de
 * {@link ExtracaoIa}. Sem ferramentas.
 */
@Component
public class ExtracaoSpringAi implements IaExtracaoService.ChamadorExtracao {

  private static final Logger LOG = LoggerFactory.getLogger(ExtracaoSpringAi.class);
  static final String OP_EXTRACAO = "extracao";

  private final Supplier<ChatClient> chatClient;
  private final Supplier<List<String>> reserva;
  private final OpcoesOpenRouter opcoes;
  private final PrecosIa precos;
  private final long readTimeoutMs;
  private final String formato = new BeanOutputConverter<>(ExtracaoIa.class).getFormat();
  private MeterRegistry meterRegistry = new SimpleMeterRegistry();
  private volatile ChatClient cliente;

  @Autowired
  public ExtracaoSpringAi(
      ObjectProvider<ChatClient.Builder> chatClientBuilder,
      AiClient aiClient,
      OpcoesOpenRouter opcoes,
      PrecosIa precos,
      @Value("${ai.openrouter.read-timeout-ms:25000}") long readTimeoutMs) {
    this(
        () -> {
          ChatClient.Builder builder = chatClientBuilder.getIfAvailable();
          if (builder == null) {
            throw new IllegalStateException("Spring AI sem ChatClient (OPENROUTER_API_KEY?)");
          }
          return builder.build();
        },
        aiClient::modelosReserva,
        opcoes,
        precos,
        readTimeoutMs);
  }

  ExtracaoSpringAi(
      Supplier<ChatClient> chatClient,
      Supplier<List<String>> reserva,
      OpcoesOpenRouter opcoes,
      PrecosIa precos,
      long readTimeoutMs) {
    this.chatClient = chatClient;
    this.reserva = reserva;
    this.opcoes = opcoes;
    this.precos = precos;
    this.readTimeoutMs = readTimeoutMs;
  }

  @Autowired(required = false)
  public void setMeterRegistry(MeterRegistry meterRegistry) {
    this.meterRegistry = meterRegistry;
  }

  @Override
  public AiClient.RespostaCompletar chamar(
      String instrucaoSistema, String prompt, AiClient.OpcoesCompletar opcoesExtracao) {
    List<UsoIa> usos = new ArrayList<>();
    int[] chamadas = {0};
    String sistema = instrucaoSistema + "\n\n" + formato;
    AiClient.RespostaCompletar resposta =
        tentarEmLista(
            sistema, prompt, opcoesExtracao, opcoesExtracao.modelos(), false, usos, chamadas);
    if (resposta != null) {
      return resposta;
    }
    List<String> modelosReserva = reserva.get();
    if (!modelosReserva.isEmpty() && !modelosReserva.equals(opcoesExtracao.modelos())) {
      LOG.warn("Cascata da extração falhou. Indo para o último recurso: {}", modelosReserva);
      resposta =
          tentarEmLista(sistema, prompt, opcoesExtracao, modelosReserva, true, usos, chamadas);
      if (resposta != null) {
        return resposta;
      }
    }
    throw new com.controlefinanceiro.ai.CascataEsgotadaException(
        "Serviço de IA indisponível no momento. Tente novamente em instantes.", usos);
  }

  private AiClient.RespostaCompletar tentarEmLista(
      String sistema,
      String prompt,
      AiClient.OpcoesCompletar o,
      List<String> lista,
      boolean etapaReserva,
      List<UsoIa> usos,
      int[] chamadas) {
    for (int i = 0; i < lista.size(); i++) {
      String modelo = lista.get(i);
      boolean degradado = etapaReserva || i > 0;
      for (int tentativa = 1; tentativa <= o.tentativasPorModelo(); tentativa++) {
        chamadas[0]++;
        long inicio = System.nanoTime();
        ChatResponse resposta;
        try {
          resposta = chamar(modelo, sistema, prompt, o);
        } catch (RuntimeException e) {
          FalhaChamadaIa falha = FalhaChamadaIa.de(e, modelo);
          UsoIa uso = UsoIa.falha(OP_EXTRACAO, modelo);
          usos.add(uso);
          metricas(uso, falha.timeout() ? "timeout" : "erro", inicio);
          falha.logar();
          if (falha.semProvedor()) {
            break;
          }
          boolean repete =
              falha.timeout()
                  || falha.status() == 402
                  || falha.status() == 429
                  || falha.status() >= 500;
          if (repete && tentativa < o.tentativasPorModelo()) {
            long retryAfter = falha.retryAfterMs();
            dormir(
                retryAfter >= 0
                    ? retryAfter
                    : o.esperaInicialMs() * (long) Math.pow(2, tentativa - 1));
            continue;
          }
          break;
        }

        UsoIa uso = UsoSpringAi.extrair(resposta, OP_EXTRACAO, modelo, precos);
        usos.add(uso);
        String conteudo = texto(resposta);
        if (conteudo == null
            || conteudo.isBlank()
            || (o.conteudoValido() != null && !o.conteudoValido().test(conteudo))) {
          metricas(uso, "erro", inicio);
          LOG.warn(
              "Modelo {} devolveu conteúdo fora do esperado (tentativa {}). Avançando de modelo.",
              modelo,
              tentativa);
          break;
        }
        metricas(uso, degradado ? "fallback" : "ok", inicio);
        String modeloUsado =
            resposta.getMetadata() != null
                    && resposta.getMetadata().getModel() != null
                    && !resposta.getMetadata().getModel().isBlank()
                ? resposta.getMetadata().getModel()
                : modelo;
        LOG.info("Extração servida pelo modelo {} (chamada {})", modeloUsado, chamadas[0]);
        return new AiClient.RespostaCompletar(
            conteudo, modeloUsado, degradado, chamadas[0], List.copyOf(usos));
      }
    }
    return null;
  }

  private ChatResponse chamar(
      String modelo, String sistema, String prompt, AiClient.OpcoesCompletar o) {
    double temperatura = o.temperatura() == null ? 0.0 : o.temperatura();
    int maxTokens = o.maxTokens() == null ? 8000 : o.maxTokens();
    return cliente()
        .prompt()
        .messages(List.of(new SystemMessage(sistema), new UserMessage(prompt)))
        .options(
            opcoes.builderPara(modelo, temperatura, maxTokens, Duration.ofMillis(readTimeoutMs)))
        .call()
        .chatResponse();
  }

  private ChatClient cliente() {
    ChatClient atual = cliente;
    if (atual == null) {
      synchronized (this) {
        if (cliente == null) {
          cliente = chatClient.get();
        }
        atual = cliente;
      }
    }
    return atual;
  }

  private void metricas(UsoIa uso, String resultado, long inicio) {
    AiClient.registrarMetricas(
        meterRegistry, uso, resultado, Duration.ofNanos(System.nanoTime() - inicio));
  }

  private static String texto(ChatResponse resposta) {
    if (resposta == null
        || resposta.getResult() == null
        || resposta.getResult().getOutput() == null) {
      return null;
    }
    return resposta.getResult().getOutput().getText();
  }

  private static void dormir(long ms) {
    if (ms <= 0) {
      return;
    }
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
