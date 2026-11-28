package com.controlefinanceiro.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

/** Item 1: a retenção também roda na inicialização, numa thread à parte. */
class AiMemoriaRetencaoJobTest {

  @Test
  @DisplayName("ApplicationReadyEvent dispara a limpeza sem bloquear quem publicou o evento")
  void limpezaRodaNaInicializacaoSemBloquear() throws Exception {
    AiMemoriaRetencaoService service = mock(AiMemoriaRetencaoService.class);
    CountDownLatch liberar = new CountDownLatch(1);
    when(service.limpar(any(), eq(90)))
        .thenAnswer(
            i -> {
              liberar.await(5, TimeUnit.SECONDS);
              return new AiMemoriaRetencaoService.Resultado(0, 0);
            });
    AiMemoriaRetencaoJob job = new AiMemoriaRetencaoJob(service, 90, true);

    long inicio = System.nanoTime();
    job.aoIniciar();
    long duracaoMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicio);

    assertThat(duracaoMs).as("aoIniciar não pode esperar a limpeza").isLessThan(1000);
    verify(service, timeout(2000)).limpar(any(Instant.class), eq(90));
    liberar.countDown();

    assertThat(
            AiMemoriaRetencaoJob.class
                .getMethod("aoIniciar")
                .getAnnotation(EventListener.class)
                .value())
        .containsExactly(ApplicationReadyEvent.class);
  }

  @Test
  @DisplayName("na inicialização desligada (ou prazo <= 0) não limpa; falha nunca propaga")
  void desligadoEFalhaSegura() {
    AiMemoriaRetencaoService service = mock(AiMemoriaRetencaoService.class);
    new AiMemoriaRetencaoJob(service, 90, false).aoIniciar();
    new AiMemoriaRetencaoJob(service, 0, true).executar();
    verifyNoInteractions(service);

    AiMemoriaRetencaoService quebrado = mock(AiMemoriaRetencaoService.class);
    when(quebrado.limpar(any(), eq(90))).thenThrow(new IllegalStateException("db fora"));
    assertThatCode(() -> new AiMemoriaRetencaoJob(quebrado, 90, true).executar())
        .doesNotThrowAnyException();
  }
}
