package com.controlefinanceiro.ai.springai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.controlefinanceiro.ai.AiResponse;
import com.controlefinanceiro.ai.SanitizadorPrompt;
import com.controlefinanceiro.ai.UsoIa;
import com.controlefinanceiro.ai.tools.ContextoFerramenta;
import com.controlefinanceiro.ai.tools.FerramentasFinanceiras;
import com.controlefinanceiro.ai.tools.ResultadoFerramenta;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.autoconfigure.ToolCallingAutoConfiguration;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.JsonNode;

/**
 * Fase 3: ferramentas nativas (@Tool) com ChatModel falso que devolve tool calls. O
 * ToolCallingManager vem da autoconfiguração do Spring AI, com os limites por propriedade e o nosso
 * processador de exceções.
 */
class FerramentasIaTest {

  private static final Map<String, Object> CONTEXTO_BASE =
      Map.of(FerramentasIa.CHAVE_EMPRESA, 1L, FerramentasIa.CHAVE_USUARIO, 7L);

  private final ApplicationContextRunner contexto =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(ToolCallingAutoConfiguration.class))
          .withBean(ProcessadorExcecaoFerramentas.class)
          .withPropertyValues(
              "spring.ai.tools.limits.max-total-tool-calls=3",
              "spring.ai.tools.limits.max-calls-per-tool-default=2");

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private FerramentasFinanceiras financeiras;
  private FerramentasIa ferramentas;

  @BeforeEach
  void preparar() {
    logs.start();
    ((Logger) LoggerFactory.getLogger(ProcessadorExcecaoFerramentas.class)).addAppender(logs);
    financeiras = mock(FerramentasFinanceiras.class);
    ferramentas =
        new FerramentasIa(
            financeiras, mock(com.controlefinanceiro.ai.tools.FerramentaContasAPagar.class));
  }

  @AfterEach
  void soltar() {
    ((Logger) LoggerFactory.getLogger(ProcessadorExcecaoFerramentas.class)).detachAppender(logs);
  }

  /** ChatModel falso: devolve as respostas na ordem e guarda os prompts recebidos. */
  private static final class ModeloFalso implements ChatModel {
    final List<Prompt> prompts = new ArrayList<>();
    final Deque<Supplier<AssistantMessage>> respostas = new ArrayDeque<>();
    Supplier<AssistantMessage> padrao;

    /**
     * Como o OpenAiChatModel: opções com suporte a ferramentas. O ChatClient parte de getOptions();
     * com o ChatOptions simples padrão, as ferramentas seriam ignoradas.
     */
    @Override
    public org.springframework.ai.chat.prompt.ChatOptions getOptions() {
      return org.springframework.ai.model.tool.ToolCallingChatOptions.builder().build();
    }

    @Override
    public ChatResponse call(Prompt prompt) {
      prompts.add(prompt);
      Supplier<AssistantMessage> proxima = respostas.isEmpty() ? padrao : respostas.poll();
      return new ChatResponse(List.of(new Generation(proxima.get())));
    }
  }

  private static Supplier<AssistantMessage> chamar(String ferramenta, String argsJson) {
    return () ->
        AssistantMessage.builder()
            .content("")
            .toolCalls(
                List.of(
                    new AssistantMessage.ToolCall(
                        "id-" + ferramenta + "-" + System.nanoTime(),
                        "function",
                        ferramenta,
                        argsJson)))
            .build();
  }

  private static Supplier<AssistantMessage> texto(String conteudo) {
    return () -> AssistantMessage.builder().content(conteudo).build();
  }

  private static String ultimaRespostaDeFerramenta(ModeloFalso modelo) {
    List<Message> mensagens = modelo.prompts.get(modelo.prompts.size() - 1).getInstructions();
    ToolResponseMessage resposta = (ToolResponseMessage) mensagens.get(mensagens.size() - 1);
    return resposta.getResponses().get(0).responseData();
  }

  private ChatResponse conversar(
      ToolCallingManager manager, ModeloFalso modelo, Map<String, Object> toolContext) {
    ChatClient cliente =
        ChatClient.builder(modelo)
            .defaultAdvisors(ToolCallingAdvisor.builder().toolCallingManager(manager).build())
            .build();
    return cliente
        .prompt()
        .user("pergunta")
        .tools(ferramentas)
        .toolContext(toolContext)
        .call()
        .chatResponse();
  }

  private static String texto(ChatResponse resposta) {
    return resposta.getResult().getOutput().getText();
  }

  @Test
  @DisplayName("empresaId/usuarioId vêm só do ToolContext, mesmo se o modelo os enviar")
  void tenantVemDoContexto() {
    when(financeiras.consultarHistoricoEComparativo(any(), any()))
        .thenReturn(new ResultadoFerramenta("{\"totais\":[]}"));
    ModeloFalso modelo = new ModeloFalso();
    modelo.respostas.add(
        chamar(
            "consultar_historico_e_comparativo",
            "{\"meses\":3,\"empresaId\":999,\"usuarioId\":888,\"empresa_id\":999}"));
    modelo.respostas.add(texto("pronto"));

    contexto.run(
        ctx -> {
          ChatResponse resposta =
              conversar(ctx.getBean(ToolCallingManager.class), modelo, CONTEXTO_BASE);
          assertThat(texto(resposta)).isEqualTo("pronto");
          assertThat(FerramentasIa.limiteAtingido(resposta)).isFalse();
        });

    ArgumentCaptor<JsonNode> args = ArgumentCaptor.forClass(JsonNode.class);
    ArgumentCaptor<ContextoFerramenta> ctxFerramenta =
        ArgumentCaptor.forClass(ContextoFerramenta.class);
    verify(financeiras).consultarHistoricoEComparativo(args.capture(), ctxFerramenta.capture());
    assertThat(ctxFerramenta.getValue()).isEqualTo(new ContextoFerramenta(1L, 7L));
    assertThat(args.getValue().path("meses").asInt()).isEqualTo(3);
    assertThat(args.getValue().has("empresaId")).isFalse();
    // Resultado volta ao modelo sanitizado e entre <resultado_ferramenta>.
    assertThat(ultimaRespostaDeFerramenta(modelo))
        .startsWith("<" + SanitizadorPrompt.TAG_FERRAMENTA + ">")
        .contains("totais");
  }

  @Test
  @DisplayName("listar_contas_a_pagar: tenant do ToolContext; filtros do modelo repassados")
  void contasAPagarTenantDoContexto() {
    com.controlefinanceiro.ai.tools.FerramentaContasAPagar contas =
        mock(com.controlefinanceiro.ai.tools.FerramentaContasAPagar.class);
    when(contas.listar(any(), any())).thenReturn(new ResultadoFerramenta("{\"quantidade\":0}"));
    ferramentas = new FerramentasIa(financeiras, contas);
    ModeloFalso modelo = new ModeloFalso();
    modelo.respostas.add(
        chamar(
            "listar_contas_a_pagar",
            "{\"status\":\"VENCIDO\",\"vencimentoAte\":\"2026-12-31\",\"empresaId\":999,"
                + "\"usuarioId\":888}"));
    modelo.respostas.add(texto("pronto"));

    contexto.run(
        ctx -> {
          ChatResponse resposta =
              conversar(ctx.getBean(ToolCallingManager.class), modelo, CONTEXTO_BASE);
          assertThat(texto(resposta)).isEqualTo("pronto");
        });

    ArgumentCaptor<JsonNode> args = ArgumentCaptor.forClass(JsonNode.class);
    ArgumentCaptor<ContextoFerramenta> ctxFerramenta =
        ArgumentCaptor.forClass(ContextoFerramenta.class);
    verify(contas).listar(args.capture(), ctxFerramenta.capture());
    assertThat(ctxFerramenta.getValue()).isEqualTo(new ContextoFerramenta(1L, 7L));
    assertThat(args.getValue().path("status").asString()).isEqualTo("VENCIDO");
    assertThat(args.getValue().path("vencimentoAte").asString()).isEqualTo("2026-12-31");
    assertThat(args.getValue().has("vencimentoDe")).isFalse();
    assertThat(args.getValue().has("empresaId")).isFalse();
    assertThat(ultimaRespostaDeFerramenta(modelo)).contains("quantidade");
  }

  @Test
  @DisplayName("schema das ferramentas não expõe empresaId/usuarioId; só o obrigatório é required")
  void schemaSemTenant() {
    ToolCallback[] callbacks =
        MethodToolCallbackProvider.builder().toolObjects(ferramentas).build().getToolCallbacks();

    assertThat(callbacks)
        .extracting(c -> c.getToolDefinition().name())
        .containsExactlyInAnyOrder(
            "listar_categorias",
            "consultar_historico_e_comparativo",
            "diagnosticar_orcamento_50_30_20",
            "detectar_ralos_e_recorrencias",
            "simular_quitacao_ou_juros",
            "consultar_base_conhecimento",
            "listar_contas_a_pagar");
    for (ToolCallback c : callbacks) {
      String schema = c.getToolDefinition().inputSchema();
      assertThat(schema).as(c.getToolDefinition().name()).doesNotContainIgnoringCase("empresa");
      assertThat(schema).as(c.getToolDefinition().name()).doesNotContainIgnoringCase("usuario");
      assertThat(schema).doesNotContain("ToolContext");
    }
    String rag =
        java.util.Arrays.stream(callbacks)
            .filter(c -> c.getToolDefinition().name().equals("consultar_base_conhecimento"))
            .findFirst()
            .orElseThrow()
            .getToolDefinition()
            .inputSchema();
    assertThat(rag).contains("\"required\"").contains("\"query\"");
    assertThat(rag.substring(rag.indexOf("\"required\""))).doesNotContain("topK");
  }

  @Test
  @DisplayName("limite: 2 chamadas por ferramenta; a 3ª é barrada e vira o esclarecimento atual")
  void limitePorFerramenta() {
    when(financeiras.consultarHistoricoEComparativo(any(), any()))
        .thenReturn(new ResultadoFerramenta("{}"));
    ModeloFalso modelo = new ModeloFalso();
    modelo.padrao = chamar("consultar_historico_e_comparativo", "{}");

    contexto.run(
        ctx -> {
          // O ToolCallingAdvisor não propaga a exceção: devolve uma geração marcada com o
          // finishReason do limite e um texto em inglês, que nunca pode chegar ao usuário.
          ChatResponse resposta =
              conversar(ctx.getBean(ToolCallingManager.class), modelo, CONTEXTO_BASE);
          assertThat(FerramentasIa.limiteAtingido(resposta)).isTrue();
        });

    verify(financeiras, times(2)).consultarHistoricoEComparativo(any(), any());
    AiResponse esclarecimento = FerramentasIa.respostaLimiteAtingido();
    assertThat(esclarecimento.intent()).isEqualTo("esclarecimento");
    assertThat(esclarecimento.resposta())
        .isEqualTo("Não consegui concluir a consulta com segurança. Pode reformular a pergunta?");
  }

  @Test
  @DisplayName("limite: 3 chamadas no total por turno, mesmo alternando ferramentas")
  void limiteTotal() {
    when(financeiras.listarCategorias(any(), any())).thenReturn(new ResultadoFerramenta("{}"));
    when(financeiras.consultarHistoricoEComparativo(any(), any()))
        .thenReturn(new ResultadoFerramenta("{}"));
    when(financeiras.diagnosticarOrcamento503020(any(), any()))
        .thenReturn(new ResultadoFerramenta("{}"));
    when(financeiras.detectarRalosERecorrencias(any(), any()))
        .thenReturn(new ResultadoFerramenta("{}"));
    ModeloFalso modelo = new ModeloFalso();
    modelo.respostas.add(chamar("listar_categorias", "{}"));
    modelo.respostas.add(chamar("consultar_historico_e_comparativo", "{}"));
    modelo.respostas.add(chamar("diagnosticar_orcamento_50_30_20", "{}"));
    modelo.respostas.add(chamar("detectar_ralos_e_recorrencias", "{}"));
    modelo.padrao = texto("nunca chega aqui");

    contexto.run(
        ctx ->
            assertThat(
                    FerramentasIa.limiteAtingido(
                        conversar(ctx.getBean(ToolCallingManager.class), modelo, CONTEXTO_BASE)))
                .isTrue());

    verify(financeiras).listarCategorias(any(), any());
    verify(financeiras).consultarHistoricoEComparativo(any(), any());
    verify(financeiras).diagnosticarOrcamento503020(any(), any());
    verify(financeiras, times(0)).detectarRalosERecorrencias(any(), any());
  }

  @Test
  @DisplayName("exceção na ferramenta: o modelo recebe só a mensagem genérica; log só com a classe")
  void excecaoNaoVaza() {
    when(financeiras.consultarHistoricoEComparativo(any(), any()))
        .thenThrow(
            new IllegalStateException(
                "ERROR: relation \"lancamento\" ... SELECT * FROM lancamento WHERE empresa_id=1"));
    ModeloFalso modelo = new ModeloFalso();
    modelo.respostas.add(chamar("consultar_historico_e_comparativo", "{}"));
    modelo.respostas.add(texto("desculpe"));

    contexto.run(
        ctx -> {
          assertThat(ctx.getBean(ToolExecutionExceptionProcessor.class))
              .isInstanceOf(ProcessadorExcecaoFerramentas.class);
          assertThat(texto(conversar(ctx.getBean(ToolCallingManager.class), modelo, CONTEXTO_BASE)))
              .isEqualTo("desculpe");
        });

    String paraOModelo = ultimaRespostaDeFerramenta(modelo);
    assertThat(paraOModelo).isEqualTo(ProcessadorExcecaoFerramentas.MENSAGEM_GENERICA);
    assertThat(paraOModelo).doesNotContain("SELECT").doesNotContain("Exception");
    assertThat(logs.list)
        .filteredOn(e -> e.getLevel() == Level.WARN)
        .extracting(ILoggingEvent::getFormattedMessage)
        .anyMatch(m -> m.contains("IllegalStateException"))
        .noneMatch(m -> m.contains("SELECT"));
    assertThat(logs.list).allMatch(e -> e.getThrowableProxy() == null);
  }

  @Test
  @DisplayName("RAG: citações e uso do embedding vão para o coletor da mensagem")
  void ragColetaCitacoesEUso() {
    AiResponse.AiCitacao citacao = new AiResponse.AiCitacao("02", "Res. 4.549", "BCB", "2023", "1");
    UsoIa uso = new UsoIa("embedding", "m/emb", 8, 0, new BigDecimal("0.0000016"), 1);
    when(financeiras.consultarBaseConhecimento(any(), any()))
        .thenReturn(new ResultadoFerramenta("{\"trechos\":[1]}", List.of(citacao), List.of(uso)));
    ColetorFerramentas coletor = new ColetorFerramentas();
    ModeloFalso modelo = new ModeloFalso();
    modelo.respostas.add(
        chamar("consultar_base_conhecimento", "{\"query\":\"juros do rotativo\"}"));
    modelo.respostas.add(texto("ok"));

    contexto.run(
        ctx ->
            conversar(
                ctx.getBean(ToolCallingManager.class),
                modelo,
                FerramentasIa.contexto(1L, 7L, coletor)));

    assertThat(coletor.citacoes()).containsExactly(citacao);
    assertThat(coletor.usos()).containsExactly(uso);
    ArgumentCaptor<JsonNode> args = ArgumentCaptor.forClass(JsonNode.class);
    verify(financeiras).consultarBaseConhecimento(args.capture(), any());
    assertThat(args.getValue().path("query").asString()).isEqualTo("juros do rotativo");
  }

  @Test
  @DisplayName("ToolContext sem empresa/usuário: a ferramenta não executa (mensagem genérica)")
  void contextoSemTenant() {
    ModeloFalso modelo = new ModeloFalso();
    modelo.respostas.add(chamar("listar_categorias", "{}"));
    modelo.respostas.add(texto("ok"));

    contexto.run(
        ctx -> conversar(ctx.getBean(ToolCallingManager.class), modelo, Map.of("outro", "x")));

    verify(financeiras, times(0)).listarCategorias(any(), any());
    assertThat(ultimaRespostaDeFerramenta(modelo))
        .isEqualTo(ProcessadorExcecaoFerramentas.MENSAGEM_GENERICA);
  }
}
