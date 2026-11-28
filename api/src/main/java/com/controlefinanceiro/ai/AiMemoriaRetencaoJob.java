package com.controlefinanceiro.ai;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Retenção LGPD da memória do chat: uma vez por dia apaga as mensagens de {@code
 * ai_memoria_mensagem} mais antigas que {@code ai.memoria.retencao-dias} (padrão 90) e as sessões
 * que ficaram sem mensagens e não são atualizadas desde o mesmo prazo (sessão vazia recém-criada
 * fica). Vale para todas as empresas. {@code retencao-dias <= 0} desliga a limpeza.
 */
@Component
public class AiMemoriaRetencaoJob {

  private static final Logger LOG = LoggerFactory.getLogger(AiMemoriaRetencaoJob.class);

  private static final String APAGAR_MENSAGENS =
      "DELETE FROM ai_memoria_mensagem WHERE criado_em < ?";

  private static final String APAGAR_SESSOES_VAZIAS =
      """
      DELETE FROM ai_memoria_sessao s
       WHERE s.atualizado_em < ?
         AND NOT EXISTS (SELECT 1 FROM ai_memoria_mensagem m WHERE m.sessao_id = s.id)
      """;

  /** Quantidade de linhas apagadas em uma execução. */
  public record Resultado(int mensagens, int sessoes) {}

  private final JdbcTemplate jdbc;
  private final int retencaoDias;

  public AiMemoriaRetencaoJob(
      JdbcTemplate jdbc, @Value("${ai.memoria.retencao-dias:90}") int retencaoDias) {
    this.jdbc = jdbc;
    this.retencaoDias = retencaoDias;
  }

  public int retencaoDias() {
    return retencaoDias;
  }

  @Scheduled(cron = "${ai.memoria.retencao-cron:0 30 3 * * *}", zone = "America/Sao_Paulo")
  public void executar() {
    try {
      limpar(Instant.now());
    } catch (RuntimeException e) {
      // Falha na limpeza não pode derrubar o agendador; tenta de novo no dia seguinte.
      LOG.warn("Retenção da memória da IA falhou: {}", e.getClass().getSimpleName());
    }
  }

  /** Apaga o que passou do prazo em relação a {@code agora} (estritamente mais antigo). */
  @Transactional
  public Resultado limpar(Instant agora) {
    if (retencaoDias <= 0) {
      return new Resultado(0, 0);
    }
    Timestamp limite = Timestamp.from(agora.minus(retencaoDias, ChronoUnit.DAYS));
    int mensagens = jdbc.update(APAGAR_MENSAGENS, limite);
    int sessoes = jdbc.update(APAGAR_SESSOES_VAZIAS, limite);
    LOG.info(
        "Retenção da memória da IA ({} dias): {} mensagens e {} sessões apagadas",
        retencaoDias,
        mensagens,
        sessoes);
    return new Resultado(mensagens, sessoes);
  }
}
