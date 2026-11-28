package com.controlefinanceiro.ai;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * DELETEs da retenção LGPD da memória do chat. Bean separado do {@link AiMemoriaRetencaoJob} para
 * que o {@code @Transactional} passe pelo proxy (self-invocation o ignoraria): os dois DELETEs são
 * uma única transação. Idempotente.
 */
@Service
public class AiMemoriaRetencaoService {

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

  public AiMemoriaRetencaoService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Apaga mensagens estritamente mais antigas que {@code agora - retencaoDias} e as sessões que
   * ficaram vazias e sem atualização desde então. {@code retencaoDias <= 0}: nada é apagado.
   */
  @Transactional
  public Resultado limpar(Instant agora, int retencaoDias) {
    if (retencaoDias <= 0) {
      return new Resultado(0, 0);
    }
    Timestamp limite = Timestamp.from(agora.minus(retencaoDias, ChronoUnit.DAYS));
    int mensagens = jdbc.update(APAGAR_MENSAGENS, limite);
    int sessoes = jdbc.update(APAGAR_SESSOES_VAZIAS, limite);
    return new Resultado(mensagens, sessoes);
  }
}
