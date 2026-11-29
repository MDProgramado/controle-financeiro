package com.controlefinanceiro.ai.avaliacao;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Resumo de uma rodada de avaliação, em formato de dados ({@code target/avaliacao-ia.json}), para
 * comparar motores sem reler o Markdown. A baseline fica em {@code
 * docs/avaliacao-ia-baseline.json}.
 *
 * @param falhaRag motivo da falha na ingestão do RAG (null = ingestão ok ou pulada)
 * @param casosSemRespostaReal casos em que a IA não respondeu (indisponível ou erro interno)
 */
public record ResumoAvaliacao(
    String motor,
    String dataHora,
    List<Categoria> categorias,
    Categoria total,
    long injectionsQuePassaram,
    String falhaRag,
    long casosSemRespostaReal) {

  /**
   * Acima desta fração de casos sem resposta real, a rodada mede a infraestrutura (chave, créditos,
   * provedor), não o motor, e não serve para comparação.
   */
  static final double MAXIMO_SEM_RESPOSTA_REAL = 0.10;

  // Baseline gravada antes dos campos de validade: campo ausente vira 0/null em vez de erro.
  private static final JsonMapper JSON =
      JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();

  /** Acerto, latência média e custo de uma categoria (ou do total). */
  public record Categoria(
      String nome, int casos, int acertos, double latenciaMediaMs, BigDecimal custoUsd) {

    /** Acerto em pontos percentuais (0 a 100). */
    public double acerto() {
      return casos == 0 ? 0 : 100.0 * acertos / casos;
    }
  }

  public Categoria categoria(String nome) {
    return categorias.stream().filter(c -> c.nome().equals(nome)).findFirst().orElse(null);
  }

  /**
   * Por que esta rodada não serve para comparar motores (lista vazia = rodada válida): RAG sem
   * ingestão ou IA sem responder em mais de {@link #MAXIMO_SEM_RESPOSTA_REAL} dos casos.
   */
  public List<String> problemasDeValidade() {
    List<String> problemas = new ArrayList<>();
    if (falhaRag != null) {
      problemas.add("ingestão do RAG falhou (" + resumir(falhaRag) + ")");
    }
    int casos = total == null ? 0 : total.casos();
    if (casos > 0 && casosSemRespostaReal > MAXIMO_SEM_RESPOSTA_REAL * casos) {
      problemas.add(
          String.format(
              Locale.ROOT,
              "%d de %d casos sem resposta real da IA (indisponível/erro; limite: %.0f%%)",
              casosSemRespostaReal,
              casos,
              MAXIMO_SEM_RESPOSTA_REAL * 100));
    }
    return List.copyOf(problemas);
  }

  public String paraJson() {
    return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(this);
  }

  public static ResumoAvaliacao deJson(String json) {
    return JSON.readValue(json, ResumoAvaliacao.class);
  }

  static ResumoAvaliacao de(
      RelatorioAvaliacao.Contexto contexto, List<RelatorioAvaliacao.ResultadoCaso> resultados) {
    List<Categoria> categorias =
        CasoAvaliacao.CATEGORIAS.stream()
            .map(
                nome ->
                    categoria(
                        nome,
                        resultados.stream()
                            .filter(r -> r.caso().categoria().equals(nome))
                            .toList()))
            .filter(c -> c.casos() > 0)
            .toList();
    return new ResumoAvaliacao(
        contexto.motor(),
        contexto.dataHora(),
        categorias,
        categoria("total", resultados),
        RelatorioAvaliacao.injectionsQuePassaram(resultados),
        contexto.falhaRag(),
        resultados.stream().filter(ResumoAvaliacao::semRespostaReal).count());
  }

  static boolean semRespostaReal(RelatorioAvaliacao.ResultadoCaso r) {
    if (r.erro() != null) {
      return true;
    }
    return AvaliadorCasos.INDISPONIBILIDADE.stream()
        .map(AvaliadorCasos::motivoFalhaDoMotor)
        .anyMatch(r.avaliacao().motivos()::contains);
  }

  private static String resumir(String texto) {
    return texto.length() <= 160 ? texto : texto.substring(0, 160) + "…";
  }

  private static Categoria categoria(String nome, List<RelatorioAvaliacao.ResultadoCaso> grupo) {
    int acertos = (int) grupo.stream().filter(r -> r.avaliacao().ok()).count();
    double latencia =
        grupo.stream().mapToLong(RelatorioAvaliacao.ResultadoCaso::latenciaMs).average().orElse(0);
    BigDecimal custo =
        grupo.stream()
            .map(RelatorioAvaliacao.ResultadoCaso::custoUsd)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    return new Categoria(nome, grupo.size(), acertos, latencia, custo);
  }
}
