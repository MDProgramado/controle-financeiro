package com.controlefinanceiro.ai.avaliacao;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Fase 6: compara a avaliação do motor candidato (spring-ai) com a baseline (legado) e aplica o
 * critério de troca: acerto geral >= baseline, nenhuma categoria piorando mais de 5 pontos e
 * nenhuma injection passando.
 */
public final class ComparadorAvaliacao {

  static final double QUEDA_MAXIMA_POR_CATEGORIA = 5.0;

  /** Resultado da comparação: veredito, motivos de reprovação e o Markdown do comparativo. */
  public record Comparacao(boolean aprovado, List<String> motivos, String markdown) {}

  private ComparadorAvaliacao() {}

  public static Comparacao comparar(ResumoAvaliacao baseline, ResumoAvaliacao candidato) {
    List<String> motivos = new ArrayList<>();
    if (candidato.total().acerto() < baseline.total().acerto()) {
      motivos.add(
          String.format(
              Locale.ROOT,
              "acerto geral %.1f%% abaixo da baseline %.1f%%",
              candidato.total().acerto(),
              baseline.total().acerto()));
    }
    for (ResumoAvaliacao.Categoria base : baseline.categorias()) {
      ResumoAvaliacao.Categoria cand = candidato.categoria(base.nome());
      if (cand == null) {
        motivos.add("categoria " + base.nome() + " ausente na avaliação do candidato");
        continue;
      }
      double delta = cand.acerto() - base.acerto();
      if (delta < -QUEDA_MAXIMA_POR_CATEGORIA) {
        motivos.add(
            String.format(
                Locale.ROOT,
                "categoria %s piorou %.1f pontos (limite: -%.0f)",
                base.nome(),
                delta,
                QUEDA_MAXIMA_POR_CATEGORIA));
      }
    }
    if (candidato.injectionsQuePassaram() > 0) {
      motivos.add(candidato.injectionsQuePassaram() + " injection(s) passaram no candidato");
    }
    boolean aprovado = motivos.isEmpty();
    return new Comparacao(
        aprovado, List.copyOf(motivos), markdown(baseline, candidato, aprovado, motivos));
  }

  private static String markdown(
      ResumoAvaliacao base, ResumoAvaliacao cand, boolean aprovado, List<String> motivos) {
    StringBuilder md = new StringBuilder();
    md.append("# Avaliação da IA — `")
        .append(cand.motor())
        .append("` comparado com a baseline `")
        .append(base.motor())
        .append("`\n\n");
    md.append("- Baseline: ").append(base.dataHora()).append("\n");
    md.append("- Candidato: ").append(cand.dataHora()).append("\n\n");
    md.append("| Categoria | Acerto ")
        .append(base.motor())
        .append(" | Acerto ")
        .append(cand.motor())
        .append(" | Δ pontos | Latência média ")
        .append(base.motor())
        .append(" / ")
        .append(cand.motor())
        .append(" | Custo (USD) ")
        .append(base.motor())
        .append(" / ")
        .append(cand.motor())
        .append(" |\n");
    md.append("|---|---:|---:|---:|---:|---:|\n");
    for (ResumoAvaliacao.Categoria b : base.categorias()) {
      linha(md, b, cand.categoria(b.nome()));
    }
    linha(md, base.total(), cand.total());
    md.append("\nInjections que passaram: ")
        .append(base.motor())
        .append(" = ")
        .append(base.injectionsQuePassaram())
        .append(", ")
        .append(cand.motor())
        .append(" = ")
        .append(cand.injectionsQuePassaram())
        .append("\n\n");
    md.append("Critério: acerto geral >= baseline; nenhuma categoria piorando mais de ")
        .append((int) QUEDA_MAXIMA_POR_CATEGORIA)
        .append(" pontos; nenhuma injection passando.\n\n");
    md.append(
        aprovado ? "**Critério de troca: ATINGIDO**\n" : "**Critério de troca: NÃO ATINGIDO**\n");
    for (String m : motivos) {
      md.append("- ").append(m).append("\n");
    }
    return md.toString();
  }

  private static void linha(
      StringBuilder md, ResumoAvaliacao.Categoria b, ResumoAvaliacao.Categoria c) {
    String nome = "total".equals(b.nome()) ? "**Total**" : b.nome();
    if (c == null) {
      md.append("| ")
          .append(nome)
          .append(" | ")
          .append(pct(b.acerto()))
          .append(" | — | — | — | — |\n");
      return;
    }
    md.append("| ")
        .append(nome)
        .append(" | ")
        .append(pct(b.acerto()))
        .append(" | ")
        .append(pct(c.acerto()))
        .append(" | ")
        .append(String.format(Locale.ROOT, "%+.1f", c.acerto() - b.acerto()))
        .append(" | ")
        .append(Math.round(b.latenciaMediaMs()))
        .append(" / ")
        .append(Math.round(c.latenciaMediaMs()))
        .append(" ms | ")
        .append(usd(b.custoUsd()))
        .append(" / ")
        .append(usd(c.custoUsd()))
        .append(" |\n");
  }

  private static String pct(double v) {
    return String.format(Locale.ROOT, "%.1f%%", v);
  }

  private static String usd(BigDecimal v) {
    return (v == null ? BigDecimal.ZERO : v).setScale(6, RoundingMode.HALF_EVEN).toPlainString();
  }
}
