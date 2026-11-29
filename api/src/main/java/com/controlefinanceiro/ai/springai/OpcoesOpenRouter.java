package com.controlefinanceiro.ai.springai;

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
    return opcoes(modelo, temperaturaChat, maxTokensChat);
  }

  public OpenAiChatOptions paraExtracao(String modelo) {
    return opcoes(modelo, temperaturaExtracao, maxTokensExtracao);
  }

  private OpenAiChatOptions opcoes(String modelo, double temperatura, int maxTokens) {
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("provider", Map.of("data_collection", dataCollection, "zdr", zdr));
    extra.put("reasoning", Map.of("effort", "low", "exclude", true));
    return OpenAiChatOptions.builder()
        .model(modelo)
        .temperature(temperatura)
        .maxTokens(maxTokens)
        .extraBody(extra)
        .build();
  }
}
