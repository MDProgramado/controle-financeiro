package com.controlefinanceiro.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Corpo que sai para a Cloud API da Meta, contra um servidor HTTP local de verdade. */
class WhatsappEnvioServiceTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final List<JsonNode> enviados = new ArrayList<>();
  private HttpServer servidor;
  private WhatsappEnvioService envio;
  private WhatsappMensagemProcessadaRepository mensagens;
  private volatile int statusDaMeta = 200;

  @BeforeEach
  void subir() throws IOException {
    servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    servidor.createContext(
        "/",
        troca -> {
          byte[] corpo = troca.getRequestBody().readAllBytes();
          synchronized (enviados) {
            enviados.add(JSON.readTree(new String(corpo, StandardCharsets.UTF_8)));
          }
          byte[] resposta =
              "{\"messages\":[{\"id\":\"wamid.x\"}]}".getBytes(StandardCharsets.UTF_8);
          troca.getResponseHeaders().add("Content-Type", "application/json");
          troca.sendResponseHeaders(statusDaMeta, resposta.length);
          troca.getResponseBody().write(resposta);
          troca.close();
        });
    servidor.start();
    mensagens = mock(WhatsappMensagemProcessadaRepository.class);
    envio =
        new WhatsappEnvioService(
            mensagens,
            RestClient.builder(),
            "http://127.0.0.1:" + servidor.getAddress().getPort(),
            "123456",
            "token-de-teste",
            "codigo_verificacao_gastos");
  }

  @AfterEach
  void derrubar() {
    servidor.stop(0);
  }

  @Test
  @DisplayName("'to' sai só com dígitos, venha o número com '+' (cadastro) ou sem (from da Meta)")
  void toSoComDigitos() {
    envio.enviarTexto("+5571999888777", "oi", null);
    envio.enviarTexto("5571999888777", "oi de novo", null);

    assertThat(enviados).extracting(n -> n.get("to").asString()).containsOnly("5571999888777");
  }

  @Test
  @DisplayName("resposta longa vai em partes de até 4000 caracteres, em ordem, sem perder texto")
  void respostaLongaEmPartes() {
    String paragrafo = "Linha de explicação sobre o orçamento. ".repeat(50).trim(); // ~1950
    String texto = String.join("\n\n", paragrafo, paragrafo, paragrafo, paragrafo); // ~7800

    envio.enviarTexto("5571999888777", texto, null);

    List<String> partes = enviados.stream().map(n -> n.get("text").get("body").asString()).toList();
    assertThat(partes).hasSize(2);
    assertThat(partes).allSatisfy(p -> assertThat(p.length()).isLessThanOrEqualTo(4000));
    assertThat(String.join("\n\n", partes)).isEqualTo(texto);
  }

  @Test
  @DisplayName("Meta recusa o envio: FALHA_ENVIO fica registrado mesmo com a mensagem já reservada")
  void falhaDeEnvioRegistrada() {
    statusDaMeta = 500;
    org.mockito.Mockito.when(mensagens.existsByMessageId("wamid-falha")).thenReturn(true);

    envio.enviarTexto("5571999888777", "oi", "wamid-falha");

    org.mockito.Mockito.verify(mensagens).registrarResultado("wamid-falha", "FALHA_ENVIO");
  }

  @Test
  @DisplayName("texto vazio não é enviado (a Meta recusa corpo vazio)")
  void textoVazioNaoEnvia() {
    envio.enviarTexto("5571999888777", "   ", null);

    assertThat(enviados).isEmpty();
  }
}
