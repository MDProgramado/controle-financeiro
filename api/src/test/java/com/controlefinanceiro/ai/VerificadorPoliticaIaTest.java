package com.controlefinanceiro.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Item 5: smoke check opcional da política de dados na inicialização. */
class VerificadorPoliticaIaTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String URL = "https://openrouter.test/api/v1/chat/completions";

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

  @BeforeEach
  void capturar() {
    logs.start();
    ((Logger) LoggerFactory.getLogger(VerificadorPoliticaIa.class)).addAppender(logs);
  }

  @AfterEach
  void soltar() {
    ((Logger) LoggerFactory.getLogger(VerificadorPoliticaIa.class)).detachAppender(logs);
  }

  private void aguardarLogDaThread(String thread) {
    long limite = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < limite) {
      synchronized (logs) {
        if (logs.list.stream().anyMatch(e -> thread.equals(e.getThreadName()))) {
          return;
        }
      }
      Thread.onSpinWait();
    }
    throw new AssertionError("a thread " + thread + " não logou em 5 s");
  }

  private List<String> warns() {
    return logs.list.stream()
        .filter(e -> e.getLevel() == Level.WARN)
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  @Test
  @DisplayName("padrão desligado: não faz nenhuma chamada")
  void desligadoNaoChama() {
    AiClient aiClient = mock(AiClient.class);

    new VerificadorPoliticaIa(aiClient, false).aoIniciar();

    verifyNoInteractions(aiClient);
  }

  @Test
  @DisplayName("chamada mínima com a política a cada modelo; WARN só para quem não tem provedor")
  void warnParaModeloSemProvedor() {
    List<Map<String, Object>> corpos = new ArrayList<>();
    RestClient.Builder builder = RestClient.builder().baseUrl("https://openrouter.test/api/v1");
    MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
    servidor
        .expect(ExpectedCount.once(), requestTo(URL))
        .andExpect(
            r ->
                corpos.add(
                    MAPPER.readValue(
                        ((MockClientHttpRequest) r).getBodyAsString(StandardCharsets.UTF_8),
                        new TypeReference<Map<String, Object>>() {})))
        .andRespond(
            withStatus(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body(
                    "{\"error\":{\"message\":\"No endpoints found matching your data policy\"}}"));
    servidor
        .expect(ExpectedCount.once(), requestTo(URL))
        .andRespond(
            withSuccess(
                "{\"choices\":[{\"message\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}",
                MediaType.APPLICATION_JSON));
    AiClient aiClient = new AiClient(List.of("modelo/a"), List.of("modelo/b"), builder.build());

    List<String> semProvedor = new VerificadorPoliticaIa(aiClient, true).verificar();

    assertThat(semProvedor).containsExactly("modelo/a");
    assertThat(warns()).hasSize(1).first().asString().contains("modelo/a");
    Map<String, Object> corpo = corpos.get(0);
    assertThat(corpo).containsEntry("model", "modelo/a").containsEntry("max_tokens", 1);
    assertThat(corpo).containsEntry("provider", Map.of("data_collection", "deny", "zdr", true));
    servidor.verify();
  }

  @Test
  @DisplayName("falha inesperada na verificação nunca propaga (a aplicação sobe)")
  void falhaNuncaPropaga() {
    AiClient aiClient = mock(AiClient.class);
    when(aiClient.modelosDaCascata()).thenReturn(List.of("modelo/x"));
    when(aiClient.verificarPolitica(anyString())).thenThrow(new IllegalStateException("boom"));
    VerificadorPoliticaIa verificador = new VerificadorPoliticaIa(aiClient, true);

    assertThatCode(verificador::verificar).doesNotThrowAnyException();
    assertThatCode(verificador::aoIniciar).doesNotThrowAnyException();
    // aoIniciar loga numa thread à parte: espera ela terminar. Se ela ainda estivesse logando
    // quando
    // o próximo teste anexa o appender, o Logback podia ficar com a lista antiga de appenders em
    // cache, e o WARN do próximo teste não seria capturado (falha intermitente).
    aguardarLogDaThread("verifica-politica-ia");

    AiClient quebrado = mock(AiClient.class);
    when(quebrado.modelosDaCascata()).thenThrow(new IllegalStateException("boom"));
    assertThat(new VerificadorPoliticaIa(quebrado, true).verificar()).isEmpty();
  }
}
