package com.controlefinanceiro.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class TokenEstaticoFilterTest {

  @AfterEach
  void limpar() {
    SecurityContextHolder.clearContext();
  }

  private static MockHttpServletResponse executar(
      TokenEstaticoFilter filtro, String metodo, String caminho, String header, String valor)
      throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest(metodo, caminho);
    if (header != null) {
      request.addHeader(header, valor);
    }
    MockHttpServletResponse response = new MockHttpServletResponse();
    filtro.doFilter(request, response, new MockFilterChain());
    return response;
  }

  private static String papel() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    return auth == null
        ? null
        : auth.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .findFirst()
            .orElse(null);
  }

  @Test
  @DisplayName("token de métricas vale só para prometheus e info, nunca para a ingestão do RAG")
  void tokenMetricasCaminhos() throws Exception {
    TokenEstaticoFilter filtro = TokenEstaticoFilter.metricas("segredo-m");

    for (String[] rota :
        new String[][] {
          {"GET", "/actuator/prometheus"},
          {"GET", "/actuator/info"}
        }) {
      SecurityContextHolder.clearContext();
      MockHttpServletResponse r =
          executar(filtro, rota[0], rota[1], TokenEstaticoFilter.HEADER_METRICAS, "segredo-m");
      assertThat(r.getStatus()).isEqualTo(200);
      assertThat(papel()).as(rota[1]).isEqualTo("ROLE_METRICS");
    }

    SecurityContextHolder.clearContext();
    executar(
        filtro, "POST", "/api/ai/rag/ingestir", TokenEstaticoFilter.HEADER_METRICAS, "segredo-m");
    assertThat(papel()).as("ingestão").isNull();
  }

  @Test
  @DisplayName("token da plataforma só vale para POST /api/ai/rag/ingestir")
  void tokenPlataformaSoIngestao() throws Exception {
    TokenEstaticoFilter filtro = TokenEstaticoFilter.plataforma("segredo-p");

    executar(
        filtro, "POST", "/api/ai/rag/ingestir", TokenEstaticoFilter.HEADER_PLATAFORMA, "segredo-p");
    assertThat(papel()).isEqualTo("ROLE_PLATFORM_ADMIN");

    SecurityContextHolder.clearContext();
    executar(
        filtro, "GET", "/actuator/prometheus", TokenEstaticoFilter.HEADER_PLATAFORMA, "segredo-p");
    assertThat(papel()).isNull();

    executar(
        filtro, "GET", "/api/ai/rag/status", TokenEstaticoFilter.HEADER_PLATAFORMA, "segredo-p");
    assertThat(papel()).isNull();
  }

  @Test
  @DisplayName("token errado ou não configurado responde 401; sem header o filtro não age")
  void tokenErradoOuAusente() throws Exception {
    assertThat(
            executar(
                    TokenEstaticoFilter.plataforma("segredo-p"),
                    "POST",
                    "/api/ai/rag/ingestir",
                    TokenEstaticoFilter.HEADER_PLATAFORMA,
                    "errado")
                .getStatus())
        .isEqualTo(401);
    assertThat(
            executar(
                    TokenEstaticoFilter.plataforma(""),
                    "POST",
                    "/api/ai/rag/ingestir",
                    TokenEstaticoFilter.HEADER_PLATAFORMA,
                    "qualquer")
                .getStatus())
        .isEqualTo(401);
    MockHttpServletResponse semHeader =
        executar(TokenEstaticoFilter.metricas("segredo-m"), "GET", "/actuator/info", null, null);
    assertThat(semHeader.getStatus()).isEqualTo(200);
    assertThat(papel()).isNull();
  }
}
