package com.controlefinanceiro.ai.motor;

import static org.assertj.core.api.Assertions.assertThat;

import com.controlefinanceiro.ai.AiController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Fase 4: com ai.motor=spring-ai (e sem chave, como nos testes) a aplicação sobe, o motor ativo é o
 * MotorSpringAi e o chat (AiController) passa por ele.
 */
@Testcontainers
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = "ai.motor=spring-ai")
@ActiveProfiles("it")
class MotorSpringAiContextoIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  @Autowired private MotorIa motor;
  @Autowired private AiController controller;

  @Test
  @DisplayName("ai.motor=spring-ai: MotorSpringAi ativo e usado pelo AiController")
  void motorSpringAiAtivo() {
    assertThat(motor).isInstanceOf(MotorSpringAi.class);
    assertThat(motor.nome()).isEqualTo("spring-ai");
    assertThat(ReflectionTestUtils.getField(controller, "motor")).isSameAs(motor);
  }
}
