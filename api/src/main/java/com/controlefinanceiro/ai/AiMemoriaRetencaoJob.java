package com.controlefinanceiro.ai;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Retenção LGPD da memória do chat: todo dia ({@code ai.memoria.retencao-cron}, 03:30
 * America/Sao_Paulo) e também logo após a aplicação subir (numa thread à parte, sem atrasar o
 * readiness), apaga as mensagens mais antigas que {@code ai.memoria.retencao-dias} (padrão 90) e as
 * sessões que ficaram vazias. A limpeza é idempotente; os DELETEs ficam no {@link
 * AiMemoriaRetencaoService} (transação única). {@code retencao-dias <= 0} desliga.
 */
@Component
public class AiMemoriaRetencaoJob {

  private static final Logger LOG = LoggerFactory.getLogger(AiMemoriaRetencaoJob.class);

  private final AiMemoriaRetencaoService service;
  private final int retencaoDias;
  private final boolean naInicializacao;

  public AiMemoriaRetencaoJob(
      AiMemoriaRetencaoService service,
      @Value("${ai.memoria.retencao-dias:90}") int retencaoDias,
      @Value("${ai.memoria.retencao-na-inicializacao:true}") boolean naInicializacao) {
    this.service = service;
    this.retencaoDias = retencaoDias;
    this.naInicializacao = naInicializacao;
  }

  public int retencaoDias() {
    return retencaoDias;
  }

  /** Também limpa ao subir: um deploy diário pode nunca coincidir com o cron. */
  @EventListener(ApplicationReadyEvent.class)
  public void aoIniciar() {
    if (!naInicializacao) {
      return;
    }
    try {
      Thread.ofVirtual().name("retencao-memoria-ia").start(this::executar);
    } catch (RuntimeException e) {
      LOG.warn("Retenção da memória da IA não iniciou: {}", e.getClass().getSimpleName());
    }
  }

  @Scheduled(cron = "${ai.memoria.retencao-cron:0 30 3 * * *}", zone = "America/Sao_Paulo")
  public void executar() {
    if (retencaoDias <= 0) {
      return;
    }
    try {
      AiMemoriaRetencaoService.Resultado r = service.limpar(Instant.now(), retencaoDias);
      LOG.info(
          "Retenção da memória da IA ({} dias): {} mensagens e {} sessões apagadas",
          retencaoDias,
          r.mensagens(),
          r.sessoes());
    } catch (RuntimeException e) {
      // Falha na limpeza não pode derrubar o agendador; tenta de novo na próxima execução.
      LOG.warn("Retenção da memória da IA falhou: {}", e.getClass().getSimpleName());
    }
  }
}
