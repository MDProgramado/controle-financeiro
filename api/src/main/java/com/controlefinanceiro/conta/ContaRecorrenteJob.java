package com.controlefinanceiro.conta;

import com.controlefinanceiro.common.Relogio;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Gera as contas a pagar das contas fixas: todo dia ({@code contas.recorrentes.cron}, 06:00
 * America/Sao_Paulo) e também logo após a aplicação subir (numa thread à parte), porque a instância
 * pode hibernar e o cron não disparar. A geração é idempotente e recupera atraso (ver {@link
 * ContaRecorrenteGerador}).
 */
@Component
public class ContaRecorrenteJob {

  private static final Logger LOG = LoggerFactory.getLogger(ContaRecorrenteJob.class);

  private final ContaRecorrenteGerador gerador;
  private final Relogio relogio;
  private final boolean naInicializacao;

  public ContaRecorrenteJob(
      ContaRecorrenteGerador gerador,
      Relogio relogio,
      @Value("${contas.recorrentes.na-inicializacao:true}") boolean naInicializacao) {
    this.gerador = gerador;
    this.relogio = relogio;
    this.naInicializacao = naInicializacao;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void aoIniciar() {
    if (!naInicializacao) {
      return;
    }
    try {
      Thread.ofVirtual().name("contas-recorrentes").start(this::executar);
    } catch (RuntimeException e) {
      LOG.warn("Geração das contas fixas não iniciou: {}", e.getClass().getSimpleName());
    }
  }

  @Scheduled(cron = "${contas.recorrentes.cron:0 0 6 * * *}", zone = "America/Sao_Paulo")
  public void executar() {
    try {
      int geradas = gerador.gerarPendentes(relogio.hoje());
      LOG.info("Contas fixas: {} contas a pagar geradas", geradas);
    } catch (RuntimeException e) {
      // Falha não derruba o agendador; tenta de novo na próxima execução (idempotente).
      LOG.warn("Geração das contas fixas falhou: {}", e.getClass().getSimpleName());
    }
  }
}
