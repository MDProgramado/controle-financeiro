package com.controlefinanceiro.ai.springai;

import com.controlefinanceiro.ai.AiClient;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIServiceException;
import java.util.Locale;

/**
 * Classifica a falha de uma chamada do motor Spring AI com as MESMAS regras da cascata do motor
 * legado ({@code AiClient.completarComUso}):
 *
 * <ul>
 *   <li>avança de modelo: HTTP 402, 429 e 5xx, "sem provedor compatível" com a política de dados
 *       (404/400) e erro de reasoning (400), além de timeout/E/S;
 *   <li>encerra com "IA indisponível": outros status HTTP (401, 403, 400 comum...);
 *   <li>qualquer outra exceção é inesperada (erro interno).
 * </ul>
 */
final class ClassificadorFalhaIa {

  enum Tipo {
    RECUPERAVEL,
    TIMEOUT,
    DEFINITIVA,
    INESPERADA
  }

  /**
   * @param status HTTP da OpenRouter (0 quando não houve resposta HTTP)
   */
  record Falha(Tipo tipo, int status, boolean semProvedor) {
    boolean avanca() {
      return tipo == Tipo.RECUPERAVEL || tipo == Tipo.TIMEOUT;
    }
  }

  private ClassificadorFalhaIa() {}

  static Falha classificar(Throwable erro) {
    for (Throwable t = erro; t != null; t = t.getCause() == t ? null : t.getCause()) {
      if (t instanceof OpenAIServiceException servico) {
        int status = servico.statusCode();
        String corpo = corpo(servico);
        boolean semProvedor = AiClient.semProvedorCompativel(status, corpo);
        boolean reasoning =
            status == 400 && corpo != null && corpo.toLowerCase(Locale.ROOT).contains("reasoning");
        boolean recuperavel = status == 402 || status == 429 || status >= 500;
        return new Falha(
            semProvedor || reasoning || recuperavel ? Tipo.RECUPERAVEL : Tipo.DEFINITIVA,
            status,
            semProvedor);
      }
      if (t instanceof OpenAIIoException
          || t instanceof java.io.InterruptedIOException
          || t instanceof java.net.http.HttpTimeoutException) {
        return new Falha(Tipo.TIMEOUT, 0, false);
      }
    }
    return new Falha(Tipo.INESPERADA, 0, false);
  }

  private static String corpo(OpenAIServiceException servico) {
    try {
      return servico.body() == null ? null : servico.body().toString();
    } catch (RuntimeException e) {
      return null;
    }
  }
}
