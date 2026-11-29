package com.controlefinanceiro.ai;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Monta o {@link RestClient} da OpenRouter usado pelo chat, pela extração e pelos embeddings.
 *
 * <p>Usa o {@link HttpClient} do JDK, e não o {@code SimpleClientHttpRequestFactory}
 * (HttpURLConnection), que:
 *
 * <ul>
 *   <li>descarta o corpo de respostas 401, onde a OpenRouter explica o erro;
 *   <li>reenvia o POST em silêncio quando a leitura estoura o timeout ({@code
 *       sun.net.http.retryPost}): custo e espera em dobro, e o erro chega como {@code
 *       RestClientException} genérico em vez de {@code ResourceAccessException}.
 * </ul>
 *
 * <p>HTTP/1.1 fixo, como antes (sem mudar o protocolo com a OpenRouter nesta correção).
 */
public final class OpenRouterHttp {

  public static final String BASE_URL = "https://openrouter.ai/api/v1";

  private OpenRouterHttp() {}

  public static RestClient criar(
      String baseUrl, String apiKey, int connectTimeoutMs, int readTimeoutMs) {
    HttpClient http =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofMillis(connectTimeoutMs))
            .build();
    JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(http);
    fabrica.setReadTimeout(Duration.ofMillis(readTimeoutMs));
    return RestClient.builder()
        .requestFactory(fabrica)
        .baseUrl(baseUrl)
        .defaultHeader("Authorization", "Bearer " + apiKey)
        .defaultHeader("HTTP-Referer", "https://controlefinanceiro.app")
        .defaultHeader("X-Title", "Controle Financeiro IA")
        .defaultHeader("Accept", MediaType.APPLICATION_JSON_VALUE)
        .build();
  }

  /**
   * Faz um POST com corpo JSON e devolve o corpo bruto da resposta. Falha de transporte durante a
   * leitura do corpo vira {@link ResourceAccessException}, como a falha antes dos cabeçalhos.
   *
   * <p>A OpenRouter manda os cabeçalhos logo e o corpo só quando o modelo termina. Se o read
   * timeout estoura no meio do corpo, o Spring não lança {@code ResourceAccessException}: lança um
   * {@link RestClientException} genérico ("Error while extracting response"), com a {@link
   * IOException} na causa. Sem essa tradução, os chamadores tratavam um timeout como erro interno e
   * não avançavam na cascata de modelos.
   */
  public static String postar(RestClient restClient, String uri, Object corpo) {
    try {
      return restClient
          .post()
          .uri(uri)
          .contentType(MediaType.APPLICATION_JSON)
          .body(Objects.requireNonNull(corpo))
          .retrieve()
          .body(String.class);
    } catch (RestClientResponseException | ResourceAccessException e) {
      throw e;
    } catch (RestClientException e) {
      IOException io = causaIo(e);
      if (io != null) {
        throw new ResourceAccessException("Falha lendo a resposta da OpenRouter: " + io, io);
      }
      throw e;
    }
  }

  private static IOException causaIo(Throwable e) {
    for (Throwable t = e.getCause(); t != null && t != t.getCause(); t = t.getCause()) {
      if (t instanceof IOException io) {
        return io;
      }
    }
    return null;
  }
}
