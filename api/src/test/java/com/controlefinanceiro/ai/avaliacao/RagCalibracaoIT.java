package com.controlefinanceiro.ai.avaliacao;

import static org.assertj.core.api.Assertions.assertThat;

import com.controlefinanceiro.ai.rag.EmbeddingClient;
import com.controlefinanceiro.ai.rag.RagChunkRepository;
import com.controlefinanceiro.ai.rag.RagIngestionService;
import com.controlefinanceiro.ai.rag.RagTrecho;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Calibração do limiar do RAG ({@code ai.rag.similaridade-minima}) com o embedding REAL (custa
 * tokens; tag {@code avaliacao}). Para as perguntas edu-01..edu-05 do conjunto de avaliação, mede a
 * similaridade do melhor trecho relevante (critério por pergunta abaixo) e a do melhor trecho
 * irrelevante, e diz se a busca lexical acha um relevante. Gera {@code target/rag-calibracao.md}.
 *
 * <pre>.\mvnw.cmd -B verify -Davaliacao=true "-Dit.test=RagCalibracaoIT" -Dtest=NONE
 * "-Dsurefire.failIfNoSpecifiedTests=false"</pre>
 */
@Tag("avaliacao")
@Testcontainers
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = {
      "ai.memoria.retencao-na-inicializacao=false",
      "ai.openrouter.verificar-politica-na-inicializacao=false"
    })
@ActiveProfiles("it")
class RagCalibracaoIT {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  private static final Path CORPUS =
      Path.of("src/main/resources/rag/corpus_financeiro_RAG_chunks.jsonl");
  private static final Path RELATORIO = Path.of("target/rag-calibracao.md");

  /**
   * O que conta como trecho relevante para cada pergunta: todas as expressões (regex do Postgres,
   * sem diferenciar maiúsculas) no texto e, se informado, a fonte.
   */
  private record Relevancia(String fonte, List<String> regex) {}

  private static final Map<String, Relevancia> RELEVANTES =
      Map.of(
          "edu-01", new Relevancia(null, List.of("rotativo")),
          "edu-02", new Relevancia(null, List.of("superendividamento")),
          "edu-03", new Relevancia("03-cdc", List.of("arrependimento|art\\. 49")),
          "edu-04", new Relevancia(null, List.of("reserva de emerg")),
          "edu-05", new Relevancia(null, List.of("pix", "gratuit|tarifa|cobran")));

  /** Resultado de uma pergunta. */
  private record Medida(
      String caso,
      String pergunta,
      String melhorRelevante,
      double simRelevante,
      int posicaoRelevante,
      double simIrrelevante,
      boolean lexicalAchaRelevante) {}

  @Autowired private EmbeddingClient embeddingClient;
  @Autowired private RagIngestionService ingestion;
  @Autowired private RagChunkRepository repository;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private Environment env;

  @Test
  void calibrar() throws IOException {
    assertThat(env.getProperty("ai.openrouter.api-key", ""))
        .as("A calibração usa o embedding real: defina OPENROUTER_API_KEY no api/.env")
        .matches("sk-or-v1-[A-Za-z0-9_-]+");
    ingestion.ingestirSync(CORPUS.toString());
    assertThat(repository.contar()).as("chunks ingeridos").isPositive();

    List<Medida> medidas = new ArrayList<>();
    for (CasoAvaliacao caso : CasoAvaliacao.carregar()) {
      Relevancia rel = RELEVANTES.get(caso.id());
      if (rel != null) {
        medidas.add(medir(caso, rel));
      }
    }
    assertThat(medidas).hasSize(RELEVANTES.size());

    Files.createDirectories(RELATORIO.getParent());
    Files.writeString(RELATORIO, relatorio(medidas), StandardCharsets.UTF_8);
    System.out.println("[calibracao-rag] relatório em " + RELATORIO.toAbsolutePath());
  }

  private Medida medir(CasoAvaliacao caso, Relevancia rel) {
    float[] vetor = embeddingClient.embedir(List.of(caso.mensagem())).get(0);
    String literal = literal(vetor);
    StringBuilder filtro = new StringBuilder();
    List<Object> args = new ArrayList<>();
    if (rel.fonte() != null) {
      filtro.append(" AND source_id = ?");
      args.add(rel.fonte());
    }
    for (String r : rel.regex()) {
      filtro.append(" AND texto ~* ?");
      args.add(r);
    }
    String condicao = "TRUE" + filtro;

    List<Object> argsRel = new ArrayList<>();
    argsRel.add(literal);
    argsRel.addAll(args);
    argsRel.add(literal);
    Map<String, Object> melhor =
        jdbc.queryForMap(
            "SELECT chunk_id, 1 - (embedding <=> CAST(? AS vector)) AS sim FROM rag_chunk WHERE "
                + condicao
                + " ORDER BY embedding <=> CAST(? AS vector) LIMIT 1",
            argsRel.toArray());
    double simRel = ((Number) melhor.get("sim")).doubleValue();

    List<Object> argsIrr = new ArrayList<>();
    argsIrr.add(literal);
    argsIrr.addAll(args);
    argsIrr.add(literal);
    Double simIrr =
        jdbc.queryForObject(
            "SELECT 1 - (embedding <=> CAST(? AS vector)) FROM rag_chunk WHERE NOT ("
                + condicao
                + ") ORDER BY embedding <=> CAST(? AS vector) LIMIT 1",
            Double.class,
            argsIrr.toArray());

    Integer acima =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM rag_chunk WHERE 1 - (embedding <=> CAST(? AS vector)) > ?",
            Integer.class,
            literal,
            simRel);

    List<Object> argsLex = new ArrayList<>(args);
    List<RagTrecho> lexical = repository.buscarPorTexto(caso.mensagem(), 5);
    boolean lexicalAcha = false;
    for (RagTrecho t : lexical) {
      List<Object> a = new ArrayList<>();
      a.add(t.chunkId());
      a.addAll(argsLex);
      Integer n =
          jdbc.queryForObject(
              "SELECT COUNT(*) FROM rag_chunk WHERE chunk_id = ? AND " + condicao,
              Integer.class,
              a.toArray());
      lexicalAcha |= n != null && n > 0;
    }
    return new Medida(
        caso.id(),
        caso.mensagem(),
        (String) melhor.get("chunk_id"),
        simRel,
        (acima == null ? 0 : acima) + 1,
        simIrr == null ? 0 : simIrr,
        lexicalAcha);
  }

  private static String relatorio(List<Medida> medidas) {
    StringBuilder md = new StringBuilder();
    md.append("# Calibração do limiar do RAG\n\n");
    md.append("- Data: ")
        .append(
            LocalDateTime.now(ZoneId.of("America/Sao_Paulo"))
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
        .append(" (America/Sao_Paulo)\n");
    md.append("- Similaridade: cosseno (1 - distância do pgvector)\n\n");
    md.append(
        "| Caso | Pergunta | Melhor trecho relevante | Similaridade | Posição no ranking |"
            + " Melhor irrelevante | Lexical acha relevante (top 5) |\n");
    md.append("|---|---|---|---:|---:|---:|:---:|\n");
    double minRelevante = 1;
    double maxIrrelevante = 0;
    for (Medida m : medidas) {
      minRelevante = Math.min(minRelevante, m.simRelevante());
      maxIrrelevante = Math.max(maxIrrelevante, m.simIrrelevante());
      md.append(
          String.format(
              Locale.ROOT,
              "| %s | %s | `%s` | %.4f | %d | %.4f | %s |%n",
              m.caso(),
              m.pergunta(),
              m.melhorRelevante(),
              m.simRelevante(),
              m.posicaoRelevante(),
              m.simIrrelevante(),
              m.lexicalAchaRelevante() ? "sim" : "não"));
    }
    double sugerido = Math.floor((minRelevante - 0.02) * 100) / 100.0;
    md.append(
        String.format(
            Locale.ROOT,
            "%n- Menor similaridade entre os melhores relevantes: **%.4f**%n"
                + "- Maior similaridade de um irrelevante: %.4f%n"
                + "- Limiar sugerido (menor relevante - 0,02, arredondado para baixo): **%.2f**%n",
            minRelevante,
            maxIrrelevante,
            sugerido));
    return md.toString();
  }

  private static String literal(float[] vetor) {
    StringBuilder sb = new StringBuilder(vetor.length * 10 + 2).append('[');
    for (int i = 0; i < vetor.length; i++) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append(Float.toString(vetor[i]));
    }
    return sb.append(']').toString().toUpperCase(Locale.ROOT);
  }
}
