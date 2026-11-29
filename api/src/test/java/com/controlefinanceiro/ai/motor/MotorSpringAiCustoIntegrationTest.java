package com.controlefinanceiro.ai.motor;

import static org.assertj.core.api.Assertions.assertThat;

import com.controlefinanceiro.ai.AiResponse;
import com.controlefinanceiro.usuario.TenantOnboardingService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Custo de resposta que chamou ferramenta, de ponta a ponta: ChatClient e loop de ferramentas da
 * autoconfiguração, ferramenta real contra o banco, preços do {@code application.yml} e gravação em
 * {@code ai_uso_diario}. Só o modelo é falso: uma chamada de ferramenta e depois a resposta, ambas
 * com tokens e SEM {@code usage.cost} (o caso que gravava custo zero).
 */
@Testcontainers
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = "ai.motor=spring-ai")
@ActiveProfiles("it")
class MotorSpringAiCustoIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  /** Modelo falso: 1ª chamada pede a ferramenta; as seguintes respondem a consulta. */
  static final class ModeloComFerramenta implements ChatModel {
    final List<Prompt> prompts = new ArrayList<>();

    @Override
    public ChatOptions getOptions() {
      return ToolCallingChatOptions.builder().build();
    }

    @Override
    public synchronized ChatResponse call(Prompt prompt) {
      prompts.add(prompt);
      AssistantMessage mensagem =
          prompts.size() == 1
              ? AssistantMessage.builder()
                  .content("")
                  .toolCalls(
                      List.of(
                          new AssistantMessage.ToolCall(
                              "id-1", "function", "listar_categorias", "{}")))
                  .build()
              : AssistantMessage.builder()
                  .content(
                      "{\"intent\":\"CONSULTA\",\"texto\":\"Você tem as categorias padrão.\","
                          + "\"propostas\":[],\"opcoes\":[]}")
                  .build();
      DefaultUsage uso =
          prompts.size() == 1
              ? new DefaultUsage(1000, 100, 1100)
              : new DefaultUsage(1000, 500, 1500);
      return ChatResponse.builder()
          .generations(List.of(new Generation(mensagem)))
          .metadata(ChatResponseMetadata.builder().usage(uso).build())
          .build();
    }
  }

  @TestConfiguration
  static class ModeloFalso {
    @Bean
    @Primary
    ModeloComFerramenta modeloComFerramenta() {
      return new ModeloComFerramenta();
    }
  }

  @Autowired private MotorIa motor;
  @Autowired private TenantOnboardingService onboarding;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ModeloComFerramenta modelo;

  @Test
  @DisplayName(
      "resposta com tool call sem usage.cost: custo > 0 em ai_uso_diario pelo preço configurado,"
          + " somando as 2 chamadas do loop")
  void custoComFerramentaGravadoNoUsoDiario() {
    String email = "custo-" + UUID.randomUUID().toString().substring(0, 8) + "@teste.com";
    onboarding.onboarding("Custo IA", "Custo", email, "fixture-custo-ia-2026");
    Long usuarioId =
        jdbc.queryForObject("select id from usuario where email = ?", Long.class, email);
    Long empresaId =
        jdbc.queryForObject("select empresa_id from usuario where id = ?", Long.class, usuarioId);

    AiResponse resposta =
        motor.responder(
            "sessao-custo", empresaId.toString(), usuarioId.toString(), "quais categorias tenho?");

    assertThat(resposta.intent()).isEqualTo("consulta");
    assertThat(modelo.prompts).hasSize(2);
    Map<String, Object> uso =
        jdbc.queryForMap(
            "select tokens_entrada, tokens_saida, custo_usd, chamadas from ai_uso_diario"
                + " where usuario_id = ? and operacao = 'chat'",
            usuarioId);
    assertThat(((Number) uso.get("tokens_entrada")).longValue()).isEqualTo(2000);
    assertThat(((Number) uso.get("tokens_saida")).longValue()).isEqualTo(600);
    assertThat(((Number) uso.get("chamadas")).intValue()).isEqualTo(2);
    // Preço da OpenRouter no application.yml para google/gemma-4-31b-it: 0,20 / 0,40 por 1M.
    // (1000 * 0,20 + 100 * 0,40 + 1000 * 0,20 + 500 * 0,40) / 1M = 0,00064
    assertThat((BigDecimal) uso.get("custo_usd")).isEqualByComparingTo("0.00064");
  }
}
