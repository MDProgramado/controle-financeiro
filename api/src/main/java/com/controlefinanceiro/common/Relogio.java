package com.controlefinanceiro.common;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.springframework.stereotype.Component;

/**
 * Relógio do negócio: datas SEMPRE em America/Sao_Paulo, nunca no fuso do servidor (a Render roda
 * em UTC, e às 22h de São Paulo já é o dia seguinte em UTC). Injetável para os testes fixarem o
 * instante.
 */
@Component
public class Relogio {

  public static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");

  private final Clock clock;

  public Relogio() {
    this(Clock.system(FUSO));
  }

  /** Para testes: relógio fixo; o fuso é sempre o de São Paulo. */
  public Relogio(Clock clock) {
    this.clock = clock.withZone(FUSO);
  }

  public static Relogio fixo(Instant instante) {
    return new Relogio(Clock.fixed(instante, FUSO));
  }

  /** Data de hoje em São Paulo. */
  public LocalDate hoje() {
    return LocalDate.now(clock);
  }

  /** Agora, com o offset de São Paulo. */
  public OffsetDateTime agora() {
    return OffsetDateTime.now(clock);
  }

  public Instant instante() {
    return clock.instant();
  }
}
