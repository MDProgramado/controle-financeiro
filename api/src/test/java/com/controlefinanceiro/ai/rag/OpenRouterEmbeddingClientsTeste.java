package com.controlefinanceiro.ai.rag;

import org.springframework.web.client.RestClient;

/** Acesso de testes de outros pacotes ao construtor de teste do cliente de embeddings. */
public final class OpenRouterEmbeddingClientsTeste {

  private OpenRouterEmbeddingClientsTeste() {}

  public static OpenRouterEmbeddingClient cliente(String modelo, RestClient restClient) {
    return new OpenRouterEmbeddingClient(modelo, restClient, "deny", true);
  }
}
