package com.controlefinanceiro.ai.springai;

import static org.assertj.core.api.Assertions.assertThat;

import com.controlefinanceiro.ai.motor.MotorIa;
import com.controlefinanceiro.ai.motor.MotorLegado;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Fase 2: com o Spring AI instalado e SEM OPENROUTER_API_KEY (como nos testes e num deploy sem IA)
 * a aplicação sobe e nenhum EmbeddingModel do Spring AI é criado (o RAG mantém o
 * OpenRouterEmbeddingClient próprio, com ZDR). Desde a fase 6 o padrão é spring-ai; aqui fica
 * fixado {@code ai.motor=legado}, o rollback (AI_MOTOR=legado na Render), que precisa continuar
 * subindo.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "ai.motor=legado")
@ActiveProfiles("it")
class SpringAiContextoIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  @Autowired private ApplicationContext contexto;
  @Autowired private MotorIa motor;

  @Test
  @DisplayName("rollback (ai.motor=legado): sobe sem chave, legado ativo, sem EmbeddingModel")
  void contexto() {
    assertThat(motor).isInstanceOf(MotorLegado.class);
    assertThat(motor.nome()).isEqualTo("legado");
    assertThat(contexto.getBeanNamesForType(org.springframework.ai.embedding.EmbeddingModel.class))
        .isEmpty();
    assertThat(contexto.getBeanNamesForType(com.controlefinanceiro.ai.rag.EmbeddingClient.class))
        .containsExactly("openRouterEmbeddingClient");
  }

  @Test
  @DisplayName("fase 3: exceções das ferramentas passam pelo nosso processador; tools registradas")
  void ferramentasNativas() {
    assertThat(
            contexto.getBean(
                org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor.class))
        .isInstanceOf(ProcessadorExcecaoFerramentas.class);
    assertThat(contexto.getBean(org.springframework.ai.model.tool.ToolCallingManager.class))
        .isNotNull();
    assertThat(contexto.getBean(FerramentasIa.class)).isNotNull();
  }
}
