package com.controlefinanceiro;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** O blueprint da Render declara os segredos da plataforma sem valor ({@code sync: false}). */
class RenderBlueprintTest {

  private static final Path RENDER = Path.of("..", "render.yaml");

  @Test
  @DisplayName("render.yaml declara METRICS_TOKEN, PLATFORM_ADMIN_TOKEN e o smoke check sem valor")
  @SuppressWarnings("unchecked")
  void segredosDaPlataformaComSyncFalse() throws IOException {
    // No build Docker (contexto só api/) o blueprint não existe: o teste vale no repo e no CI.
    org.junit.jupiter.api.Assumptions.assumeTrue(
        Files.exists(RENDER), "render.yaml fora do contexto de build");
    Map<String, Object> raiz;
    try (Reader in = Files.newBufferedReader(RENDER, StandardCharsets.UTF_8)) {
      raiz = new Yaml().load(in);
    }
    Map<String, Object> api =
        ((List<Map<String, Object>>) raiz.get("services"))
            .stream().filter(s -> "web".equals(s.get("type"))).findFirst().orElseThrow();
    List<Map<String, Object>> envVars = (List<Map<String, Object>>) api.get("envVars");

    for (String chave :
        List.of("METRICS_TOKEN", "PLATFORM_ADMIN_TOKEN", "AI_OPENROUTER_VERIFICAR_POLITICA")) {
      Map<String, Object> env =
          envVars.stream()
              .filter(e -> chave.equals(e.get("key")))
              .findFirst()
              .orElseThrow(() -> new AssertionError(chave + " ausente no render.yaml"));
      assertThat(env).as(chave).containsEntry("sync", false).doesNotContainKey("value");
    }
  }
}
