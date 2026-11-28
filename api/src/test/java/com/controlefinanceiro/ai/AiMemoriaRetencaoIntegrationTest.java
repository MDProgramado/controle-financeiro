package com.controlefinanceiro.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Item 6: retenção LGPD da memória do chat (ai.memoria.retencao-dias), com datas fixas. */
@Testcontainers
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = {
      "ai.memoria.retencao-dias=90",
      // A limpeza da inicialização correria em paralelo com a semeadura deste teste.
      "ai.memoria.retencao-na-inicializacao=false"
    })
@ActiveProfiles("it")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AiMemoriaRetencaoIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("pgvector/pgvector:pg16");

  private static final String SUFIXO = UUID.randomUUID().toString().substring(0, 8);
  private static final Instant AGORA = Instant.parse("2026-06-01T12:00:00Z");
  // 90 dias antes de AGORA.
  private static final Instant LIMITE = AGORA.minus(90, ChronoUnit.DAYS);
  private static final Instant ANTIGO = Instant.parse("2026-01-01T00:00:00Z");
  private static final Instant RECENTE = Instant.parse("2026-05-30T00:00:00Z");

  @Autowired private JdbcTemplate jdbc;
  @Autowired private AiMemoriaRetencaoJob job;
  @Autowired private AiMemoriaRetencaoService service;

  private Long empresa;
  private Long usuario;

  @BeforeAll
  void semear() {
    jdbc.update("insert into empresa(nome) values (?)", "Retencao " + SUFIXO);
    empresa =
        jdbc.queryForObject(
            "select id from empresa where nome = ?", Long.class, "Retencao " + SUFIXO);
    String email = "retencao-" + SUFIXO + "@teste.com";
    jdbc.update(
        "insert into usuario(empresa_id, email, senha_hash, nome, role, ativo, email_verificado,"
            + " token_version) values (?, ?, 'x', ?, 'USER', true, true, 0)",
        empresa,
        email,
        email);
    usuario = jdbc.queryForObject("select id from usuario where email = ?", Long.class, email);
  }

  @AfterAll
  void limpar() {
    if (empresa == null) {
      return;
    }
    jdbc.update("delete from ai_memoria_sessao where empresa_id = ?", empresa);
    jdbc.update("delete from usuario where empresa_id = ?", empresa);
    jdbc.update("delete from empresa where id = ?", empresa);
  }

  private Long sessao(String nome, Instant atualizadoEm) {
    jdbc.update(
        "insert into ai_memoria_sessao(empresa_id, usuario_id, session_id, criado_em,"
            + " atualizado_em) values (?, ?, ?, ?, ?)",
        empresa,
        usuario,
        nome + "-" + SUFIXO,
        Timestamp.from(ANTIGO),
        Timestamp.from(atualizadoEm));
    return jdbc.queryForObject(
        "select id from ai_memoria_sessao where empresa_id = ? and session_id = ?",
        Long.class,
        empresa,
        nome + "-" + SUFIXO);
  }

  private void mensagem(Long sessao, String conteudo, Instant criadoEm) {
    jdbc.update(
        "insert into ai_memoria_mensagem(sessao_id, papel, conteudo, criado_em) values (?, 'user',"
            + " ?, ?)",
        sessao,
        conteudo,
        Timestamp.from(criadoEm));
  }

  private int mensagens(Long sessao) {
    return jdbc.queryForObject(
        "select count(*) from ai_memoria_mensagem where sessao_id = ?", Integer.class, sessao);
  }

  private boolean existe(Long sessao) {
    return jdbc.queryForObject(
            "select count(*) from ai_memoria_sessao where id = ?", Integer.class, sessao)
        == 1;
  }

  @Test
  @DisplayName("apaga mensagens além do prazo e sessões que ficaram vazias; mantém o resto")
  void apagaSoOQuePassouDoPrazo() {
    Long mista = sessao("mista", ANTIGO);
    mensagem(mista, "antiga", ANTIGO);
    mensagem(mista, "no limite", LIMITE);
    mensagem(mista, "recente", RECENTE);
    Long soAntigas = sessao("so-antigas", ANTIGO);
    mensagem(soAntigas, "antiga 1", ANTIGO);
    mensagem(soAntigas, "antiga 2", LIMITE.minusSeconds(1));
    Long vaziaRecente = sessao("vazia-recente", RECENTE);
    Long vaziaAntiga = sessao("vazia-antiga", ANTIGO);

    AiMemoriaRetencaoService.Resultado r = service.limpar(AGORA, job.retencaoDias());

    assertThat(r.mensagens()).isGreaterThanOrEqualTo(3);
    assertThat(r.sessoes()).isGreaterThanOrEqualTo(2);
    assertThat(existe(mista)).isTrue();
    assertThat(
            jdbc.queryForList(
                "select conteudo from ai_memoria_mensagem where sessao_id = ? order by id",
                String.class,
                mista))
        .containsExactly("no limite", "recente");
    assertThat(existe(soAntigas)).isFalse();
    assertThat(mensagens(soAntigas)).isZero();
    assertThat(existe(vaziaRecente)).as("sessão vazia recente fica").isTrue();
    assertThat(existe(vaziaAntiga)).isFalse();
  }

  @Test
  @DisplayName("job diário agendado e prazo lido de ai.memoria.retencao-dias")
  void agendadoDiariamente() throws Exception {
    Scheduled agendamento =
        AiMemoriaRetencaoJob.class.getMethod("executar").getAnnotation(Scheduled.class);
    assertThat(agendamento).isNotNull();
    assertThat(agendamento.cron()).isEqualTo("${ai.memoria.retencao-cron:0 30 3 * * *}");
    assertThat(agendamento.zone()).isEqualTo("America/Sao_Paulo");
    assertThat(job.retencaoDias()).isEqualTo(90);
  }

  @Test
  @DisplayName("os dois DELETEs são uma transação só, também pelo caminho agendado (executar)")
  void deletesNaMesmaTransacao() {
    Long sessao = sessao("rollback", ANTIGO);
    mensagem(sessao, "antiga a", ANTIGO);
    mensagem(sessao, "antiga b", ANTIGO);
    Long outra = sessao("rollback-vazia", ANTIGO);
    // Trigger temporário: o 2º DELETE (sessões vazias) falha nesta empresa.
    jdbc.execute(
        "CREATE OR REPLACE FUNCTION falha_retencao_teste() RETURNS trigger AS $$ BEGIN"
            + " IF OLD.empresa_id = "
            + empresa
            + " THEN RAISE EXCEPTION 'falha forçada'; END IF; RETURN OLD; END $$ LANGUAGE plpgsql");
    jdbc.execute(
        "CREATE TRIGGER trg_falha_retencao_teste BEFORE DELETE ON ai_memoria_sessao"
            + " FOR EACH ROW EXECUTE FUNCTION falha_retencao_teste()");
    try {
      job.executar(); // Instant.now(): 2026-01-01 está além dos 90 dias; erro é engolido

      // Rollback do 1º DELETE: as mensagens antigas continuam lá.
      assertThat(mensagens(sessao)).isEqualTo(2);
      assertThat(existe(outra)).isTrue();
    } finally {
      jdbc.execute("DROP TRIGGER IF EXISTS trg_falha_retencao_teste ON ai_memoria_sessao");
      jdbc.execute("DROP FUNCTION IF EXISTS falha_retencao_teste()");
    }

    job.executar();
    assertThat(mensagens(sessao)).isZero();
    assertThat(existe(sessao)).isFalse();
    assertThat(existe(outra)).isFalse();
  }
}
