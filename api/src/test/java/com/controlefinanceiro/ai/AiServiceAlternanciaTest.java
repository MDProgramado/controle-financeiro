package com.controlefinanceiro.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.ai.tools.FerramentaChamada;
import com.controlefinanceiro.ai.tools.FerramentaRegistry;
import com.controlefinanceiro.ai.tools.ResultadoFerramenta;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Vários provedores rejeitam (ou degradam) conversas com duas mensagens seguidas do mesmo role. Os
 * blocos de dados vão prefixados na mensagem ATUAL do usuário, nunca numa mensagem "user" extra.
 */
class AiServiceAlternanciaTest {

  private AiClient aiClient;
  private FerramentaRegistry registry;
  private AiMemoryStore memoryStore;
  private AiService aiService;

  @BeforeEach
  void setup() {
    aiClient = TestesIa.mockAiClient();
    registry = mock(FerramentaRegistry.class);
    memoryStore = new AiMemoryStore();
    AiContextoService contextoService = mock(AiContextoService.class);
    when(contextoService.montarContexto(any(), any())).thenReturn("Totais do mês: R$ 10,00");
    aiService =
        new AiService(aiClient, memoryStore, new AiKnowledgeStore(), contextoService, registry);
  }

  @SuppressWarnings("unchecked")
  private List<List<Map<String, Object>>> enviados() {
    ArgumentCaptor<List<Map<String, Object>>> captor = ArgumentCaptor.forClass(List.class);
    verify(aiClient, atLeastOnce()).completar(captor.capture(), anyLong());
    return captor.getAllValues();
  }

  private static void assertAlterna(List<Map<String, Object>> mensagens) {
    assertThat(mensagens.get(0).get("role")).isEqualTo("system");
    for (int i = 1; i < mensagens.size(); i++) {
      assertThat(mensagens.get(i).get("role"))
          .as("roles consecutivos em %d: %s", i, mensagens)
          .isNotEqualTo(mensagens.get(i - 1).get("role"));
    }
  }

  @Test
  @DisplayName("histórico vazio: system + uma única mensagem user com dados e pergunta")
  void historicoVazio() {
    when(aiClient.completar(any(), anyLong())).thenReturn("CONSULTA|R$ 10,00");

    aiService.processar("s1", "1", "7", "quanto gastei?");

    List<Map<String, Object>> mensagens = enviados().get(0);
    assertAlterna(mensagens);
    assertThat(mensagens).hasSize(2);
    String conteudo = (String) mensagens.get(1).get("content");
    assertThat(conteudo)
        .startsWith("<dados_financeiros>\nTotais do mês: R$ 10,00\n</dados_financeiros>\n")
        .contains("<conhecimento_empresa>")
        .endsWith("</conhecimento_empresa>\n\nPergunta do usuário:\nquanto gastei?");
  }

  @Test
  @DisplayName("com histórico: blocos só na última mensagem; histórico persiste o texto original")
  void comHistorico() {
    when(aiClient.completar(any(), anyLong())).thenReturn("CONSULTA|ok", "CONSULTA|ok 2");

    aiService.processar("s2", "1", "7", "primeira");
    aiService.processar("s2", "1", "7", "segunda");

    List<Map<String, Object>> mensagens = enviados().get(1);
    assertAlterna(mensagens);
    assertThat(mensagens).hasSize(4);
    assertThat(mensagens.get(1).get("content")).isEqualTo("primeira");
    assertThat((String) mensagens.get(3).get("content"))
        .startsWith("<dados_financeiros>")
        .endsWith("Pergunta do usuário:\nsegunda");

    List<AiMessage> historico = memoryStore.obterHistorico("s2", "1", "7");
    assertThat(historico)
        .extracting(AiMessage::content)
        .containsExactly("primeira", "CONSULTA|ok", "segunda", "CONSULTA|ok 2");
  }

  @Test
  @DisplayName("histórico inconsistente (user seguido de user) é fundido, sem roles repetidos")
  void historicoInconsistente() {
    memoryStore.adicionarMensagem("s3", "1", "7", new AiMessage("user", "sem resposta"));
    when(aiClient.completar(any(), anyLong())).thenReturn("CONSULTA|ok");

    aiService.processar("s3", "1", "7", "nova pergunta");

    List<Map<String, Object>> mensagens = enviados().get(0);
    assertAlterna(mensagens);
    assertThat((String) mensagens.get(mensagens.size() - 1).get("content"))
        .endsWith("Pergunta do usuário:\nnova pergunta");
  }

  @Test
  @DisplayName("após o loop de ferramentas a alternância continua válida")
  void aposLoopDeFerramentas() {
    memoryStore.adicionarMensagem("s4", "1", "7", new AiMessage("user", "antes"));
    memoryStore.adicionarMensagem("s4", "1", "7", new AiMessage("assistant", "CONSULTA|antes"));
    when(aiClient.completar(any(), anyLong()))
        .thenReturn("FERRAMENTA|listar_categorias|{}", "CONSULTA|feito");
    when(registry.executar(any(FerramentaChamada.class), eq(1L), eq(7L)))
        .thenReturn(new ResultadoFerramenta("{\"categorias\":[]}", List.of()));

    aiService.processar("s4", "1", "7", "quais categorias?");

    List<List<Map<String, Object>>> chamadas = enviados();
    assertThat(chamadas).hasSize(2);
    chamadas.forEach(AiServiceAlternanciaTest::assertAlterna);
    List<Map<String, Object>> segunda = chamadas.get(1);
    assertThat(segunda.get(segunda.size() - 2).get("role")).isEqualTo("assistant");
    assertThat((String) segunda.get(segunda.size() - 1).get("content"))
        .startsWith("<resultado_ferramenta>");
  }
}
