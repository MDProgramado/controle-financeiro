package com.controlefinanceiro.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.common.Relogio;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LembreteVencimentoJobTest {

  private static LembreteVencimentoJob job(String instanteUtc, LembreteVencimentoService service) {
    return new LembreteVencimentoJob(service, Relogio.fixo(Instant.parse(instanteUtc)), true);
  }

  @Test
  @DisplayName("na inicialização só envia entre 09:00 e 20:00")
  void janelaDaInicializacao() {
    assertThat(LembreteVencimentoJob.podeEnviarNaInicializacao(LocalTime.of(8, 59))).isFalse();
    assertThat(LembreteVencimentoJob.podeEnviarNaInicializacao(LocalTime.of(9, 0))).isTrue();
    assertThat(LembreteVencimentoJob.podeEnviarNaInicializacao(LocalTime.of(19, 59))).isTrue();
    assertThat(LembreteVencimentoJob.podeEnviarNaInicializacao(LocalTime.of(20, 0))).isFalse();
    assertThat(LembreteVencimentoJob.podeEnviarNaInicializacao(LocalTime.of(23, 40))).isFalse();
  }

  @Test
  @DisplayName("inicialização usa a hora de São Paulo, não a do servidor (UTC)")
  void inicializacaoNoFusoDeSaoPaulo() {
    LembreteVencimentoService service = mock(LembreteVencimentoService.class);

    // 11:59 UTC = 08:59 em São Paulo: não envia.
    job("2031-03-10T11:59:00Z", service).aoIniciar();
    // 23:30 UTC = 20:30 em São Paulo: não envia.
    job("2031-03-10T23:30:00Z", service).aoIniciar();
    verify(service, after(300).never()).enviar(any());

    // 15:00 UTC = 12:00 em São Paulo: envia o dia 10.
    job("2031-03-10T15:00:00Z", service).aoIniciar();
    verify(service, timeout(2000)).enviar(LocalDate.of(2031, 3, 10));
  }

  @Test
  @DisplayName("executar usa o dia de São Paulo e não propaga exceção para o agendador")
  void executarUsaDiaDeSaoPaulo() {
    LembreteVencimentoService service = mock(LembreteVencimentoService.class);
    when(service.enviar(LocalDate.of(2031, 3, 10))).thenThrow(new IllegalStateException("x"));

    job("2031-03-11T01:30:00Z", service).executar();

    verify(service).enviar(LocalDate.of(2031, 3, 10));
  }
}
