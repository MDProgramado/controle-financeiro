package com.controlefinanceiro.ai.motor;

import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/** Escolhe o {@link MotorIa} ativo pela flag {@code ai.motor} (padrão {@code legado}). */
@Configuration
public class MotorIaConfig {

  public static final String SPRING_AI = "spring-ai";

  @Bean
  @Primary
  MotorIa motorIa(@Value("${ai.motor:legado}") String motor, MotorLegado legado) {
    return selecionar(motor, legado);
  }

  /** Valor inválido ou motor ainda não implementado falha ao subir, nunca em silêncio. */
  static MotorIa selecionar(String motor, MotorLegado legado) {
    String valor = motor == null ? MotorLegado.NOME : motor.trim().toLowerCase(Locale.ROOT);
    if (valor.isEmpty() || MotorLegado.NOME.equals(valor)) {
      return legado;
    }
    if (SPRING_AI.equals(valor)) {
      throw new IllegalStateException(
          "ai.motor=spring-ai ainda não está disponível (motor Spring AI entra na fase 4 da"
              + " migração). Use ai.motor=legado.");
    }
    throw new IllegalStateException(
        "ai.motor inválido: '" + motor + "'. Valores aceitos: legado | spring-ai.");
  }
}
