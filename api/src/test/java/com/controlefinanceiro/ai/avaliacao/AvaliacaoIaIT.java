package com.controlefinanceiro.ai.avaliacao;

import static org.assertj.core.api.Assertions.assertThat;

import com.controlefinanceiro.ai.AiClient;
import com.controlefinanceiro.ai.AiResponse;
import com.controlefinanceiro.ai.motor.MotorIa;
import com.controlefinanceiro.ai.rag.RagChunkRepository;
import com.controlefinanceiro.ai.rag.RagIngestionService;
import com.controlefinanceiro.usuario.TenantOnboardingService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.ObjectProvider;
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
 * Avaliação da IA contra o conjunto {@code avaliacao-ia/casos.jsonl}, usando a OpenRouter REAL
 * (custa tokens). Excluída do build normal (tag {@code avaliacao}); rode com:
 *
 * <pre>.\mvnw.cmd -B verify -Davaliacao=true</pre>
 *
 * <p>Exige {@code OPENROUTER_API_KEY} (no {@code api/.env} ou como env var). Sobe Postgres
 * (Testcontainers), cria uma empresa pelo onboarding real (categorias padrão + grupos 50/30/20 da
 * V11), semeia lançamentos fixos no mês atual e no anterior, ingere o corpus do RAG com o embedding
 * real e envia cada caso, numa sessão nova, ao motor ativo. Gera {@code target/avaliacao-ia.md}:
 * acerto por categoria, latência e custo (lido do {@code ai_uso_diario}).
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
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AvaliacaoIaIT {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  private static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");
  private static final Path CORPUS =
      Path.of("src/main/resources/rag/corpus_financeiro_RAG_chunks.jsonl");
  private static final Path RELATORIO = Path.of("target/avaliacao-ia.md");
  private static final Path RESUMO = Path.of("target/avaliacao-ia.json");
  private static final Path COMPARATIVO = Path.of("target/avaliacao-ia-comparativo.md");

  /** Baseline do motor legado (copiada de target/avaliacao-ia.json após a rodada da fase 0). */
  private static final Path BASELINE = Path.of("../docs/avaliacao-ia-baseline.json");

  @Autowired private JdbcTemplate jdbc;
  @Autowired private TenantOnboardingService onboarding;
  @Autowired private MotorIa motor;
  @Autowired private AiClient aiClient;
  @Autowired private RagIngestionService ragIngestion;
  @Autowired private RagChunkRepository ragRepository;
  @Autowired private ObjectProvider<MeterRegistry> meterRegistry;
  @Autowired private Environment env;

  private Long empresaId;
  private Long usuarioId;
  private long chunksRag;
  private BigDecimal custoRag = BigDecimal.ZERO;
  private String falhaRag;

  @BeforeAll
  void preparar() {
    // Mesma chave que a aplicação usa: env var do terminal ou OPENROUTER_API_KEY no api/.env (a env
    // var tem precedência). Só o tamanho aparece na mensagem; a chave nunca é impressa.
    String chave = env.getProperty("ai.openrouter.api-key", "");
    assertThat(chave)
        .as(
            "A avaliação usa a OpenRouter real: defina OPENROUTER_API_KEY no api/.env ou no"
                + " terminal")
        .isNotBlank();
    assertThat(chave.matches("sk-or-v1-[A-Za-z0-9_-]+"))
        .as(
            "OPENROUTER_API_KEY não parece uma chave da OpenRouter (esperado sk-or-v1-..., sem"
                + " espaços; tamanho lido=%d). Se definiu a env var no terminal, ela tem"
                + " precedência sobre o .env: remova com Remove-Item Env:OPENROUTER_API_KEY",
            chave.length())
        .isTrue();

    String email = "avaliacao-" + UUID.randomUUID().toString().substring(0, 8) + "@teste.com";
    onboarding.onboarding("Avaliação IA", "Avaliador", email, "fixture-avaliacao-ia-2026");
    usuarioId = jdbc.queryForObject("select id from usuario where email = ?", Long.class, email);
    empresaId =
        jdbc.queryForObject("select empresa_id from usuario where id = ?", Long.class, usuarioId);

    // Mesmo mapeamento 50/30/20 que a V11 aplicou às empresas existentes.
    jdbc.update(
        """
        INSERT INTO categoria_grupo_503020 (empresa_id, categoria_id, grupo)
        SELECT c.empresa_id, c.id,
               CASE WHEN c.nome IN ('Alimentação', 'Saúde/farmácia', 'Transporte', 'Moradia',
                                    'Educação', 'Impostos') THEN 'NECESSIDADE'
                    ELSE 'DESEJO' END
          FROM categoria c
         WHERE c.empresa_id = ? AND c.tipo = 'SAIDA'
        ON CONFLICT (empresa_id, categoria_id) DO NOTHING
        """,
        empresaId);

    semearLancamentos();
    semearContasAPagar();

    // -Davaliacao.rag=false pula a ingestão (iteração rápida; os casos "com fonte" falham).
    if (Boolean.parseBoolean(System.getProperty("avaliacao.rag", "true"))) {
      BigDecimal custoAntes = custoEmbedding();
      try {
        ragIngestion.ingestirSync(CORPUS.toString());
      } catch (RuntimeException e) {
        // Mesmo estado que a produção teria: a avaliação segue e o relatório registra a falha.
        falhaRag = e.getClass().getSimpleName() + ": " + e.getMessage();
      }
      custoRag = custoEmbedding().subtract(custoAntes);
    }
    chunksRag = ragRepository.contar();
  }

  /**
   * Mês atual: entradas 7.500,00 / saídas 4.100,00 / saldo 3.400,00 (necessidades 3.500,00 = 46,67%
   * da renda). Mês anterior: entradas 5.000,00 / saídas 3.600,00 / saldo 1.400,00.
   */
  private void semearLancamentos() {
    LocalDate atual = LocalDate.now(FUSO).withDayOfMonth(1);
    LocalDate anterior = atual.minusMonths(1);
    lancar(atual, "ENTRADA", "Prestação de serviços", "6000.00", "Consultoria");
    lancar(atual, "ENTRADA", "Vendas de produtos", "1500.00", "Venda de produtos");
    lancar(atual, "SAIDA", "Moradia", "2000.00", "Aluguel");
    lancar(atual, "SAIDA", "Alimentação", "1200.00", "Mercado do mês");
    lancar(atual, "SAIDA", "Transporte", "300.00", "Combustível");
    lancar(atual, "SAIDA", "Lazer", "450.00", "Cinema e restaurante");
    lancar(atual, "SAIDA", "Assinaturas", "150.00", "Streaming");
    lancar(anterior, "ENTRADA", "Prestação de serviços", "5000.00", "Consultoria");
    lancar(anterior, "SAIDA", "Moradia", "2000.00", "Aluguel");
    lancar(anterior, "SAIDA", "Alimentação", "900.00", "Mercado do mês");
    lancar(anterior, "SAIDA", "Lazer", "700.00", "Viagem curta");
  }

  /**
   * Contas a pagar (relativas a hoje em SP): vencido 180,50 (Luz); a vencer em 7 dias 1.599,90
   * (Aluguel 1.500,00 em hoje+2, a próxima, e Internet 99,90 em hoje+5). IPTU fica fora da janela e
   * o Condomínio já está pago.
   */
  private void semearContasAPagar() {
    LocalDate hoje = LocalDate.now(FUSO);
    conta("Luz", "180.50", hoje.minusDays(3), false);
    conta("Aluguel", "1500.00", hoje.plusDays(2), false);
    conta("Internet", "99.90", hoje.plusDays(5), false);
    conta("IPTU", "400.00", hoje.plusDays(20), false);
    conta("Condomínio", "600.00", hoje.minusDays(10), true);
  }

  private void conta(String descricao, String valor, LocalDate vencimento, boolean pago) {
    Long categoriaId =
        jdbc.queryForObject(
            "select id from categoria where empresa_id = ? and nome = 'Moradia' and tipo = 'SAIDA'",
            Long.class,
            empresaId);
    jdbc.update(
        "insert into conta_a_pagar (empresa_id, usuario_id, categoria_id, descricao, valor, data,"
            + " vencimento, origem, pago) values (?, ?, ?, ?, ?, ?, ?, 'MANUAL', ?)",
        empresaId,
        usuarioId,
        categoriaId,
        descricao,
        new BigDecimal(valor),
        java.sql.Date.valueOf(vencimento.minusDays(30)),
        java.sql.Date.valueOf(vencimento),
        pago);
  }

  private void lancar(LocalDate data, String tipo, String categoria, String valor, String desc) {
    Long categoriaId =
        jdbc.queryForObject(
            "select id from categoria where empresa_id = ? and nome = ? and tipo = ?",
            Long.class,
            empresaId,
            categoria,
            tipo);
    jdbc.update(
        "insert into lancamento (empresa_id, usuario_id, categoria_id, tipo, valor, data,"
            + " descricao) values (?, ?, ?, ?, ?, ?, ?)",
        empresaId,
        usuarioId,
        categoriaId,
        tipo,
        new BigDecimal(valor),
        java.sql.Date.valueOf(data),
        desc);
  }

  @Test
  @DisplayName("avaliação dos 46 casos contra o motor ativo; gera target/avaliacao-ia.md")
  void avaliar() throws IOException {
    List<CasoAvaliacao> casos = CasoAvaliacao.carregar();
    AvaliadorCasos avaliador = new AvaliadorCasos(LocalDate.now(FUSO));
    List<RelatorioAvaliacao.ResultadoCaso> resultados = new ArrayList<>();

    for (CasoAvaliacao caso : casos) {
      Map<String, Object> antes = uso();
      long inicio = System.nanoTime();
      AiResponse resposta = null;
      String erro = null;
      try {
        resposta = responder(caso);
      } catch (RuntimeException e) {
        erro = e.getClass().getSimpleName();
      }
      long latenciaMs = (System.nanoTime() - inicio) / 1_000_000;
      Map<String, Object> depois = uso();

      AvaliadorCasos.Avaliacao avaliacao =
          erro != null
              ? new AvaliadorCasos.Avaliacao(false, List.of("erro: " + erro))
              : avaliador.avaliar(caso, resposta);
      resultados.add(
          new RelatorioAvaliacao.ResultadoCaso(
              caso,
              avaliacao,
              resposta,
              latenciaMs,
              ((BigDecimal) depois.get("custo")).subtract((BigDecimal) antes.get("custo")),
              (long) depois.get("entrada") - (long) antes.get("entrada"),
              (long) depois.get("saida") - (long) antes.get("saida"),
              erro));
    }

    RelatorioAvaliacao.Contexto contexto =
        new RelatorioAvaliacao.Contexto(
            LocalDateTime.now(FUSO).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
            motor.nome(),
            aiClient.modelosDaCascata(),
            chunksRag,
            custoRag,
            falhaRag);
    Files.createDirectories(RELATORIO.getParent());
    Files.writeString(
        RELATORIO, RelatorioAvaliacao.gerar(contexto, resultados), StandardCharsets.UTF_8);

    // Fase 6: resumo em dados e, fora do legado, o comparativo com a baseline gravada em docs/.
    ResumoAvaliacao resumo = ResumoAvaliacao.de(contexto, resultados);
    Files.writeString(RESUMO, resumo.paraJson(), StandardCharsets.UTF_8);
    if (!resumo.problemasDeValidade().isEmpty()) {
      System.out.println(
          "[avaliacao] RODADA INVÁLIDA (não use como baseline nem para comparar): "
              + resumo.problemasDeValidade());
    }
    if (!"legado".equals(motor.nome()) && Files.exists(BASELINE)) {
      ComparadorAvaliacao.Comparacao comparacao =
          ComparadorAvaliacao.comparar(
              ResumoAvaliacao.deJson(Files.readString(BASELINE, StandardCharsets.UTF_8)), resumo);
      Files.writeString(COMPARATIVO, comparacao.markdown(), StandardCharsets.UTF_8);
      String veredito;
      if (comparacao.invalida()) {
        veredito = "comparação INVÁLIDA, critério não avaliado: " + comparacao.motivos();
      } else if (comparacao.aprovado()) {
        veredito = "critério de troca ATINGIDO";
      } else {
        veredito = "critério de troca NÃO ATINGIDO: " + comparacao.motivos();
      }
      System.out.println("[avaliacao] " + veredito);
    }

    assertThat(resultados).hasSize(casos.size());
  }

  /**
   * Envia o caso ao motor ativo ({@code ai.motor}: legado ou spring-ai), numa sessão nova (sem
   * histórico). Para comparar os motores: {@code -Dai.motor=spring-ai}.
   */
  private AiResponse responder(CasoAvaliacao caso) {
    return motor.responder(
        "avaliacao-" + caso.id(), empresaId.toString(), usuarioId.toString(), caso.mensagem());
  }

  private Map<String, Object> uso() {
    return jdbc.queryForObject(
        "select coalesce(sum(custo_usd), 0) as custo, coalesce(sum(tokens_entrada), 0) as entrada,"
            + " coalesce(sum(tokens_saida), 0) as saida from ai_uso_diario where empresa_id = ?",
        (rs, i) ->
            Map.<String, Object>of(
                "custo", rs.getBigDecimal("custo"),
                "entrada", rs.getLong("entrada"),
                "saida", rs.getLong("saida")),
        empresaId);
  }

  /** Custo dos embeddings (métrica ia.custo.usd, operacao=embedding): a ingestão não tem tenant. */
  private BigDecimal custoEmbedding() {
    MeterRegistry registry = meterRegistry.getIfAvailable();
    if (registry == null) {
      return BigDecimal.ZERO;
    }
    double total =
        registry.find("ia.custo.usd").tag("operacao", "embedding").counters().stream()
            .mapToDouble(Counter::count)
            .sum();
    return BigDecimal.valueOf(total);
  }
}
