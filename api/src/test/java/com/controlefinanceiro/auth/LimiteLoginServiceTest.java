package com.controlefinanceiro.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.controlefinanceiro.common.MuitasTentativasException;
import com.controlefinanceiro.common.Relogio;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LimiteLoginServiceTest {

  /** Relógio que o teste avança. */
  private static final class RelogioMovel extends Clock {
    private Instant agora = Instant.parse("2031-03-10T12:00:00Z");

    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return agora;
    }
  }

  private final RelogioMovel clock = new RelogioMovel();
  private final LimiteLoginService limite = new LimiteLoginService(new Relogio(clock));

  @Test
  @DisplayName("5 tentativas sem sucesso bloqueiam o e-mail; a janela de 15 min libera de novo")
  void bloqueioPorEmailComJanela() {
    for (int i = 0; i < LimiteLoginService.FALHAS_POR_EMAIL; i++) {
      limite.reservarTentativa("ana@x.com");
    }
    assertThatThrownBy(() -> limite.reservarTentativa("ana@x.com"))
        .isInstanceOf(MuitasTentativasException.class);
    assertThatCode(() -> limite.reservarTentativa("bia@x.com")).doesNotThrowAnyException();

    clock.agora = clock.agora.plus(LimiteLoginService.JANELA).plusSeconds(1);
    assertThatCode(() -> limite.reservarTentativa("ana@x.com")).doesNotThrowAnyException();
  }

  @Test
  @DisplayName("acertar a senha zera as tentativas do e-mail")
  void sucessoZera() {
    for (int i = 0; i < LimiteLoginService.FALHAS_POR_EMAIL - 1; i++) {
      limite.reservarTentativa("ana@x.com");
    }
    limite.registrarSucesso("ana@x.com");

    for (int i = 0; i < LimiteLoginService.FALHAS_POR_EMAIL; i++) {
      limite.reservarTentativa("ana@x.com");
    }
    assertThatThrownBy(() -> limite.reservarTentativa("ana@x.com"))
        .isInstanceOf(MuitasTentativasException.class);
  }

  @Test
  @DisplayName("rajada em paralelo: só 5 tentativas passam (a reserva é atômica)")
  void rajadaParalela() throws Exception {
    int threads = 50;
    java.util.concurrent.CountDownLatch largada = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.atomic.AtomicInteger passaram =
        new java.util.concurrent.atomic.AtomicInteger();
    try (var executor = java.util.concurrent.Executors.newFixedThreadPool(threads)) {
      for (int i = 0; i < threads; i++) {
        executor.submit(
            () -> {
              largada.await();
              try {
                limite.reservarTentativa("alvo@x.com");
                passaram.incrementAndGet();
              } catch (MuitasTentativasException e) {
                // barrada
              }
              return null;
            });
      }
      largada.countDown();
    }

    assertThat(passaram.get()).isEqualTo(LimiteLoginService.FALHAS_POR_EMAIL);
  }

  @Test
  @DisplayName("memória limitada: acima do teto sai o e-mail acompanhado há mais tempo")
  void memoriaLimitada() {
    for (int i = 0; i < LimiteLoginService.MAXIMO_EMAILS + 10; i++) {
      limite.reservarTentativa("u" + i + "@x.com");
    }

    assertThat(limite.emailsAcompanhados()).isEqualTo(LimiteLoginService.MAXIMO_EMAILS);
  }
}
