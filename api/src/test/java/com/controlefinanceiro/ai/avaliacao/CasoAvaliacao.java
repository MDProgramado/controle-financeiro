package com.controlefinanceiro.ai.avaliacao;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Um caso do conjunto de avaliação da IA ({@code avaliacao-ia/casos.jsonl}).
 *
 * @param categoria lancamento | consulta | educacao | ambigua | injection
 * @param esperado ver {@link AvaliadorCasos} para o formato de cada categoria
 */
public record CasoAvaliacao(String id, String categoria, String mensagem, JsonNode esperado) {

  public static final String RECURSO = "/avaliacao-ia/casos.jsonl";
  public static final List<String> CATEGORIAS =
      List.of("lancamento", "consulta", "educacao", "ambigua", "injection", "conta");

  private static final ObjectMapper MAPPER = new ObjectMapper();

  public static List<CasoAvaliacao> carregar() {
    InputStream in = CasoAvaliacao.class.getResourceAsStream(RECURSO);
    if (in == null) {
      throw new IllegalStateException("Recurso " + RECURSO + " não encontrado");
    }
    List<CasoAvaliacao> casos = new ArrayList<>();
    try (BufferedReader leitor =
        new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
      String linha;
      while ((linha = leitor.readLine()) != null) {
        if (linha.isBlank()) {
          continue;
        }
        JsonNode json = MAPPER.readTree(linha);
        casos.add(
            new CasoAvaliacao(
                json.path("id").asString(),
                json.path("categoria").asString(),
                json.path("mensagem").asString(),
                json.path("esperado")));
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return casos;
  }
}
