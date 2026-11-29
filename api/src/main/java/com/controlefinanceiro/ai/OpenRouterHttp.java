package com.controlefinanceiro.ai;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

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
}
