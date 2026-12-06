package com.controlefinanceiro.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** Os dois timeouts do envio, pelo comportamento: quanto tempo a chamada leva e como termina. */
class WhatsappEnvioServiceTimeoutTest {

  /** Bem acima do timeout curto e bem abaixo do longo: folga para máquina lenta. */
  private static final Duration LIMITE = Duration.ofSeconds(10);

  @Test
  @DisplayName("resposta lenta estoura o read timeout, mesmo com connect timeout longo")
  void readTimeoutInterrompeRespostaLenta() throws IOException {
    HttpServer servidor = servidorQueDemora(20_000);
    try {
      Instant inicio = Instant.now();

      assertThat(enviar("http://127.0.0.1:" + servidor.getAddress().getPort(), 60_000, 300))
          .isEqualTo(WhatsappEnvioService.ResultadoEnvio.INCERTO);

      assertThat(Duration.between(inicio, Instant.now())).isLessThan(LIMITE);
    } finally {
      servidor.stop(0);
    }
  }

  @Test
  @DisplayName("connect timeout curto não corta uma resposta que só demora")
  void connectTimeoutNaoCortaResposta() throws IOException {
    HttpServer servidor = servidorQueDemora(2_500);
    try {
      assertThat(enviar("http://127.0.0.1:" + servidor.getAddress().getPort(), 2_000, 30_000))
          .isEqualTo(WhatsappEnvioService.ResultadoEnvio.ACEITO);
    } finally {
      servidor.stop(0);
    }
  }

  @Test
  @DisplayName("servidor que não aceita conexão estoura o connect timeout, não o de leitura")
  void connectTimeoutInterrompeConexao() {
    Instant inicio = Instant.now();

    // 192.0.2.0/24 é reservada para documentação (RFC 5737): ninguém responde.
    assertThat(enviar("http://192.0.2.1", 300, 60_000))
        .isEqualTo(WhatsappEnvioService.ResultadoEnvio.INCERTO);

    assertThat(Duration.between(inicio, Instant.now())).isLessThan(LIMITE);
  }

  private static WhatsappEnvioService.ResultadoEnvio enviar(
      String url, int connectTimeoutMs, int readTimeoutMs) {
    return new WhatsappEnvioService(
            mock(WhatsappMensagemProcessadaRepository.class),
            RestClient.builder(),
            url,
            "123456789",
            "token-fixture",
            "template-fixture",
            connectTimeoutMs,
            readTimeoutMs)
        .enviarTemplate("5571999888777", "template-fixture", List.of("1"));
  }

  private static HttpServer servidorQueDemora(long ms) throws IOException {
    HttpServer servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    // Thread daemon: o teste não espera o atraso terminar.
    servidor.setExecutor(tarefa -> Thread.ofPlatform().daemon().start(tarefa));
    servidor.createContext(
        "/",
        troca -> {
          try {
            Thread.sleep(ms);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          troca.sendResponseHeaders(200, -1);
          troca.close();
        });
    servidor.start();
    return servidor;
  }
}
