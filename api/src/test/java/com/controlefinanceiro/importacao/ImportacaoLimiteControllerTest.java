package com.controlefinanceiro.importacao;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.controlefinanceiro.common.UsuarioAuth;
import com.controlefinanceiro.config.ProblemDetailExceptionHandler;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MultipartFile;

class ImportacaoLimiteControllerTest {

  private ImportacaoService service;
  private MockMvc mockMvc;

  @BeforeEach
  void setup() {
    service = mock(ImportacaoService.class);
    mockMvc =
        MockMvcBuilders.standaloneSetup(new ImportacaoController(service))
            .setControllerAdvice(new ProblemDetailExceptionHandler())
            .build();
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(
                new UsuarioAuth("usuario@test.com", 1L, 7L, 0, "ADMIN"), null, List.of()));
  }

  @AfterEach
  void limparContexto() {
    SecurityContextHolder.clearContext();
  }

  @Test
  @DisplayName("limite de arquivos estourado vira 429 ProblemDetail com Retry-After")
  void limiteEstouradoRetorna429ComRetryAfter() throws Exception {
    when(service.analisar(eq(1L), eq(7L), any(MultipartFile[].class)))
        .thenThrow(new LimiteImportacaoExcedidoException("Muitos arquivos em pouco tempo."));

    mockMvc
        .perform(
            multipart("/api/importacoes/pdf")
                .file(
                    new MockMultipartFile("arquivos", "a.pdf", "application/pdf", new byte[] {1})))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "3600"))
        .andExpect(jsonPath("$.status").value(429))
        .andExpect(jsonPath("$.detail").value("Muitos arquivos em pouco tempo."));
  }

  @Test
  @DisplayName("Retry-After do 429 usa o tempo informado pela regra de limite")
  void retryAfterVemDaRegraDeLimite() throws Exception {
    when(service.analisar(eq(1L), eq(7L), any(MultipartFile[].class)))
        .thenThrow(new LimiteImportacaoExcedidoException("limite diário", 123));

    mockMvc
        .perform(
            multipart("/api/importacoes/pdf")
                .file(
                    new MockMultipartFile("arquivos", "a.pdf", "application/pdf", new byte[] {1})))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "123"));
  }
}
