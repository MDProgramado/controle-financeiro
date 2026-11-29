package com.controlefinanceiro.ai.springai;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Monta as {@link OpenAiChatOptions} de cada chamada do motor Spring AI à OpenRouter, com os mesmos
 * parâmetros do motor legado ({@code AiClient.montarCorpo}):
 *
 * <ul>
 *   <li>{@code model}: o modelo da vez na cascata (a cascata continua no nosso código);
 *   <li>{@code temperature} e {@code max_tokens}: da configuração do chat ou da extração;
 *   <li>{@code extraBody}: {@code provider} = {data_collection, zdr} (política de dados LGPD) e
 *       {@code reasoning} = {effort: low, exclude: true}. O SDK da OpenAI envia o extraBody no
 *       nível raiz do JSON ({@code additionalBodyProperties}).
 * </ul>
 */
@Component
public class OpcoesOpenRouter {

  private final double temperaturaChat;
  private final int maxTokensChat;
  private final double temperaturaExtracao;
  private final int maxTokensExtracao;
  private final String dataCollection;
  private final boolean zdr;

  @Autowired
  public OpcoesOpenRouter(
      @Value("${ai.openrouter.temperatura-chat:0.2}") double temperaturaChat,
      @Value("${ai.openrouter.max-tokens-chat:2000}") int maxTokensChat,
      @Value("${ai.openrouter.temperature-extracao:0.0}") double temperaturaExtracao,
      @Value("${ai.openrouter.max-tokens-extracao:8000}") int maxTokensExtracao,
      @Value("${ai.openrouter.data-collection:deny}") String dataCollection,
      @Value("${ai.openrouter.zdr:true}") boolean zdr) {
    this.temperaturaChat = temperaturaChat;
    this.maxTokensChat = maxTokensChat;
    this.temperaturaExtracao = temperaturaExtracao;
    this.maxTokensExtracao = maxTokensExtracao;
    this.dataCollection = dataCollection;
    this.zdr = zdr;
  }

  public OpenAiChatOptions paraChat(String modelo) {
    return builderParaChat(modelo, null).build();
  }

  public OpenAiChatOptions paraExtracao(String modelo) {
    return builderParaExtracao(modelo, null).build();
  }

  /**
   * Builder (o ChatClient recebe builder de opções) com o timeout da chamada: o menor entre o
   * timeout de leitura e o que sobra do orçamento da mensagem. Nulo mantém o padrão.
   */
  public OpenAiChatOptions.Builder builderParaChat(String modelo, Duration timeout) {
    return builder(modelo, temperaturaChat, maxTokensChat, timeout);
  }

  public OpenAiChatOptions.Builder builderParaExtracao(String modelo, Duration timeout) {
    return builder(modelo, temperaturaExtracao, maxTokensExtracao, timeout);
  }

  /** Builder com temperatura e max tokens explícitos (extração: vêm do IaExtracaoService). */
  public OpenAiChatOptions.Builder builderPara(
      String modelo, double temperatura, int maxTokens, Duration timeout) {
    return builder(modelo, temperatura, maxTokens, timeout);
  }

  private OpenAiChatOptions.Builder builder(
      String modelo, double temperatura, int maxTokens, Duration timeout) {
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("provider", Map.of("data_collection", dataCollection, "zdr", zdr));
    extra.put("reasoning", Map.of("effort", "low", "exclude", true));
    OpenAiChatOptions.Builder builder = OpenAiChatOptions.builder();
    builder.model(modelo);
    builder.temperature(temperatura);
    builder.maxTokens(maxTokens);
    builder.extraBody(extra);
    if (timeout != null) {
      builder.timeout(timeout);
    }
    return builder;
  }
}
