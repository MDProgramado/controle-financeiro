package com.controlefinanceiro.ai.springai;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * Preços do {@code application.yml} (forma {@code "[modelo]"} por causa da "/") lidos pelo {@link
 * PrecosIa} como a aplicação lê, com placeholder e sobrescrita por env var.
 */
class PrecosIaTest {

  private static StandardEnvironment ambiente(Map<String, Object> envVars) throws IOException {
    StandardEnvironment env = new StandardEnvironment();
    env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
    env.getPropertySources().addFirst(new MapPropertySource("env-teste", envVars));
    for (PropertySource<?> fonte :
        new YamlPropertySourceLoader()
            .load("application.yml", new ClassPathResource("application.yml"))) {
      env.getPropertySources().addLast(fonte);
    }
    return env;
  }

  @Test
  @DisplayName("os dois modelos da cascata têm preço no application.yml (USD por 1M de tokens)")
  void modelosDaCascataTemPreco() throws IOException {
    PrecosIa precos = new PrecosIa(ambiente(Map.of()));

    assertThat(precos.temPreco("google/gemma-4-31b-it")).isTrue();
    assertThat(precos.temPreco("google/gemma-4-26b-a4b-it")).isTrue();
    // 1M de entrada + 1M de saída = preço de entrada + preço de saída.
    assertThat(precos.custo("google/gemma-4-31b-it", 1_000_000, 1_000_000))
        .isEqualByComparingTo("0.60");
    assertThat(precos.custo("google/gemma-4-26b-a4b-it", 1_000_000, 1_000_000))
        .isEqualByComparingTo("0.2925");
    assertThat(precos.temPreco("modelo/sem-preco")).isFalse();
  }

  @Test
  @DisplayName("env var AI_PRECO_* sobrescreve o preço sem deploy de código")
  void envVarSobrescreve() throws IOException {
    PrecosIa precos =
        new PrecosIa(
            ambiente(
                Map.of("AI_PRECO_GEMMA_4_31B_ENTRADA", "1.00", "AI_PRECO_GEMMA_4_31B_SAIDA", "2")));

    assertThat(precos.custo("google/gemma-4-31b-it", 1_000_000, 1_000_000))
        .isEqualByComparingTo("3.00");
  }
}
