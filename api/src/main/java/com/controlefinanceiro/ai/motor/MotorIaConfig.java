package com.controlefinanceiro.ai.motor;

import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/** Escolhe o {@link MotorIa} ativo pela flag {@code ai.motor} (padrão {@code legado}). */
@Configuration
public class MotorIaConfig {

  public static final String SPRING_AI = MotorSpringAi.NOME;

  @Bean
  @Primary
  MotorIa motorIa(
      @Value("${ai.motor:legado}") String motor, MotorLegado legado, MotorSpringAi springAi) {
    return selecionar(motor, legado, springAi);
  }

  /** Valor inválido falha ao subir, nunca em silêncio. */
  static MotorIa selecionar(String motor, MotorLegado legado, MotorSpringAi springAi) {
    String valor = motor == null ? MotorLegado.NOME : motor.trim().toLowerCase(Locale.ROOT);
    if (valor.isEmpty() || MotorLegado.NOME.equals(valor)) {
      return legado;
    }
    if (SPRING_AI.equals(valor)) {
      return springAi;
    }
    throw new IllegalStateException(
        "ai.motor inválido: '" + motor + "'. Valores aceitos: legado | spring-ai.");
  }
}
