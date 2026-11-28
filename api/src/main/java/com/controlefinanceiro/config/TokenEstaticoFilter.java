package com.controlefinanceiro.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Set;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Autenticação de operadores da plataforma (não de clientes do SaaS) por token estático vindo de
 * env var. Só age nas rotas declaradas e quando o header está presente; o ADMIN de uma empresa
 * nunca recebe esses papéis.
 *
 * <ul>
 *   <li>{@link #metricas}: {@code X-Metrics-Token} = {@code METRICS_TOKEN} concede {@code
 *       ROLE_METRICS} em {@code /actuator/prometheus}, {@code /actuator/info} e {@code POST
 *       /api/ai/rag/ingestir}.
 *   <li>{@link #plataforma}: {@code X-Platform-Admin-Token} = {@code PLATFORM_ADMIN_TOKEN} concede
 *       {@code ROLE_PLATFORM_ADMIN} só em {@code POST /api/ai/rag/ingestir} (escrita no corpus
 *       global do RAG).
 * </ul>
 *
 * <p>Token errado, ou token não configurado com header presente: 401. Comparação em tempo
 * constante.
 */
public class TokenEstaticoFilter extends OncePerRequestFilter {

  public static final String HEADER_METRICAS = "X-Metrics-Token";
  public static final String HEADER_PLATAFORMA = "X-Platform-Admin-Token";
  static final String INGESTAO_RAG = "POST /api/ai/rag/ingestir";

  private final String header;
  private final byte[] token;
  private final String papel;
  private final String principal;
  private final Set<String> rotas;

  TokenEstaticoFilter(
      String header, String token, String papel, String principal, Set<String> rotas) {
    this.header = header;
    this.token =
        token == null || token.isBlank() ? null : token.trim().getBytes(StandardCharsets.UTF_8);
    this.papel = papel;
    this.principal = principal;
    this.rotas = rotas;
  }

  /** Token do scraper de métricas ({@code METRICS_TOKEN}). */
  public static TokenEstaticoFilter metricas(String token) {
    return new TokenEstaticoFilter(
        HEADER_METRICAS,
        token,
        "ROLE_METRICS",
        "metrics-scraper",
        Set.of("GET /actuator/prometheus", "GET /actuator/info", INGESTAO_RAG));
  }

  /** Token do operador da plataforma ({@code PLATFORM_ADMIN_TOKEN}). */
  public static TokenEstaticoFilter plataforma(String token) {
    return new TokenEstaticoFilter(
        HEADER_PLATAFORMA, token, "ROLE_PLATFORM_ADMIN", "platform-admin", Set.of(INGESTAO_RAG));
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return request.getHeader(header) == null
        || !rotas.contains(request.getMethod() + " " + request.getRequestURI());
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    byte[] recebido = request.getHeader(header).trim().getBytes(StandardCharsets.UTF_8);
    if (token == null || !MessageDigest.isEqual(token, recebido)) {
      response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
      return;
    }
    SecurityContextHolder.getContext()
        .setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority(papel))));
    chain.doFilter(request, response);
  }
}
