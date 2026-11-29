package com.controlefinanceiro.ai;

import java.util.List;
import org.springframework.web.client.RestClient;

/** Acesso de testes de outros pacotes ao construtor de teste do {@link AiClient}. */
public final class AiClientsTeste {

  private AiClientsTeste() {}

  public static AiClient comRestClient(
      List<String> modelos, List<String> modelosReserva, RestClient restClient) {
    return new AiClient(modelos, modelosReserva, restClient);
  }
}
