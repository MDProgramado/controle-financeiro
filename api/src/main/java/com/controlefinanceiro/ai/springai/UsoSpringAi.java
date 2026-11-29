package com.controlefinanceiro.ai.springai;

import com.controlefinanceiro.ai.UsoIa;
import com.openai.core.JsonValue;
import com.openai.models.completions.CompletionUsage;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;

/**
 * Uso (tokens) e custo de uma resposta do Spring AI. O custo vem do {@code usage.cost} da
 * OpenRouter quando o SDK o preserva no uso nativo (propriedade adicional do {@link
 * CompletionUsage}); senão é calculado pelo preço configurado ({@link PrecosIa}).
 */
public final class UsoSpringAi {

  private UsoSpringAi() {}

  public static UsoIa extrair(
      ChatResponse resposta, String operacao, String modelo, PrecosIa precos) {
    Usage usage =
        resposta == null || resposta.getMetadata() == null
            ? null
            : resposta.getMetadata().getUsage();
    long entrada = usage == null || usage.getPromptTokens() == null ? 0 : usage.getPromptTokens();
    long saida =
        usage == null || usage.getCompletionTokens() == null ? 0 : usage.getCompletionTokens();
    BigDecimal custo = usage == null ? null : custoNativo(usage.getNativeUsage());
    if (custo == null) {
      custo = precos == null ? BigDecimal.ZERO : precos.custo(modelo, entrada, saida);
    }
    return new UsoIa(operacao, modelo, entrada, saida, custo, 1);
  }

  static BigDecimal custoNativo(Object nativo) {
    Object custo = null;
    if (nativo instanceof CompletionUsage cu) {
      JsonValue valor = cu._allProperties().get("cost");
      custo = valor == null ? null : valor.asNumber().orElse(null);
    } else if (nativo instanceof Map<?, ?> mapa) {
      custo = mapa.get("cost");
    }
    if (custo == null) {
      return null;
    }
    try {
      return new BigDecimal(custo.toString());
    } catch (NumberFormatException e) {
      return null;
    }
  }
}
