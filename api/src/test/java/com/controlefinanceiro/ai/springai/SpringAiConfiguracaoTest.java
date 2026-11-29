package com.controlefinanceiro.ai.springai;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Fase 2: o Spring AI aponta para a OpenRouter, não refaz tentativas (a cascata e o orçamento de
 * tempo continuam no nosso código), usa o mesmo timeout de leitura do legado e só ativa o chat.
 */
class SpringAiConfiguracaoTest {

  @SuppressWarnings("unchecked")
  private static Map<String, Object> no(Map<String, Object> raiz, String... caminho) {
    Map<String, Object> atual = raiz;
    for (String chave : caminho) {
      atual = (Map<String, Object>) atual.get(chave);
      assertThat(atual).as("chave %s", chave).isNotNull();
    }
    return atual;
  }

  @Test
  @DisplayName("spring.ai: OpenRouter, sem retry, timeout do legado, só chat e motor legado")
  void configuracao() throws IOException {
    Map<String, Object> raiz;
    try (InputStream in = getClass().getResourceAsStream("/application.yml")) {
      raiz = new Yaml().load(in);
    }
    Map<String, Object> openai = no(raiz, "spring", "ai", "openai");
    assertThat(openai.get("base-url")).isEqualTo("https://openrouter.ai/api/v1");
    assertThat(openai.get("api-key")).isEqualTo("${OPENROUTER_API_KEY:}");
    assertThat(openai.get("max-retries")).isEqualTo(0);
    assertThat(openai.get("timeout")).isEqualTo("${ai.openrouter.read-timeout-ms}ms");

    assertThat(no(raiz, "spring", "ai", "retry").get("max-attempts")).isEqualTo(1);

    // Fase 3: limite de chamadas de ferramenta por turno.
    Map<String, Object> limites = no(raiz, "spring", "ai", "tools", "limits");
    assertThat(limites.get("max-total-tool-calls")).isEqualTo(3);
    assertThat(limites.get("max-calls-per-tool-default")).isEqualTo(2);

    Map<String, Object> modelos = no(raiz, "spring", "ai", "model");
    assertThat(modelos.get("embedding")).isEqualTo("none");
    assertThat(modelos.get("image")).isEqualTo("none");
    assertThat(modelos.get("moderation")).isEqualTo("none");
    assertThat(no(modelos, "audio").get("speech")).isEqualTo("none");
    assertThat(no(modelos, "audio").get("transcription")).isEqualTo("none");

    assertThat(String.valueOf(no(raiz, "ai").get("motor"))).isEqualTo("${AI_MOTOR:spring-ai}");
  }
}
