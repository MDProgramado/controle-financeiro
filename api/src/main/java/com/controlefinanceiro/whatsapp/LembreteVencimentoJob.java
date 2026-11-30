package com.controlefinanceiro.whatsapp;

import com.controlefinanceiro.common.Relogio;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Dispara o lembrete de vencimento todo dia às 09:00 de America/Sao_Paulo ({@code
 * contas.lembrete.cron}) e também quando a aplicação sobe, porque a instância pode hibernar e
 * perder o cron. Ao subir, só envia entre {@link #HORA_MINIMA} e {@link #HORA_MAXIMA}: uma
 * instância que acorda de madrugada ou à noite não manda mensagem fora de hora (o dia perdido fica
 * sem lembrete; o cron do dia seguinte segue normal). O limite de 1 por usuário por dia está no
 * {@link LembreteVencimentoService}.
 */
@Component
public class LembreteVencimentoJob {

  private static final Logger LOG = LoggerFactory.getLogger(LembreteVencimentoJob.class);

  /** Antes disso, a execução da inicialização não envia (o cron das 09:00 cobre o dia). */
  static final LocalTime HORA_MINIMA = LocalTime.of(9, 0);

  /** A partir disso, a execução da inicialização também não envia (lembrete à noite incomoda). */
  static final LocalTime HORA_MAXIMA = LocalTime.of(20, 0);

  private final LembreteVencimentoService service;
  private final Relogio relogio;
  private final boolean naInicializacao;

  public LembreteVencimentoJob(
      LembreteVencimentoService service,
      Relogio relogio,
      @Value("${contas.lembrete.na-inicializacao:true}") boolean naInicializacao) {
    this.service = service;
    this.relogio = relogio;
    this.naInicializacao = naInicializacao;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void aoIniciar() {
    if (!naInicializacao) {
      return;
    }
    // Hora e dia lidos uma vez só: a thread não pode decidir às 19:59 e enviar já no dia seguinte.
    OffsetDateTime agora = relogio.agora();
    if (!podeEnviarNaInicializacao(agora.toLocalTime())) {
      return;
    }
    LocalDate dia = agora.toLocalDate();
    try {
      Thread.ofVirtual().name("lembrete-vencimento").start(() -> executar(dia));
    } catch (RuntimeException e) {
      LOG.warn("Lembrete de vencimento não iniciou: {}", e.getClass().getSimpleName());
    }
  }

  /** Na inicialização, só entre 09:00 e 20:00 de São Paulo. */
  static boolean podeEnviarNaInicializacao(LocalTime hora) {
    return !hora.isBefore(HORA_MINIMA) && hora.isBefore(HORA_MAXIMA);
  }

  @Scheduled(cron = "${contas.lembrete.cron:0 0 9 * * *}", zone = "America/Sao_Paulo")
  public void executar() {
    executar(relogio.hoje());
  }

  private void executar(LocalDate dia) {
    try {
      service.enviar(dia);
    } catch (RuntimeException e) {
      // Falha não derruba o agendador; a reserva do dia evita envio duplicado na próxima.
      LOG.warn("Lembrete de vencimento falhou: {}", e.getClass().getSimpleName());
    }
  }
}
