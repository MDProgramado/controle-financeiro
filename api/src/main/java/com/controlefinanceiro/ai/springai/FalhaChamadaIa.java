package com.controlefinanceiro.ai.springai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Falha de uma chamada do motor Spring AI já classificada (ver {@link ClassificadorFalhaIa}): diz
 * se a cascata avança de modelo e registra log sem conteúdo (só modelo, status e classe).
 */
public final class FalhaChamadaIa extends RuntimeException {

  private static final Logger LOG = LoggerFactory.getLogger(FalhaChamadaIa.class);

  private final transient ClassificadorFalhaIa.Falha falha;
  private final String modelo;
  private final String classe;

  private FalhaChamadaIa(ClassificadorFalhaIa.Falha falha, String modelo, Throwable causa) {
    super("Falha na chamada ao modelo " + modelo, causa, false, false);
    this.falha = falha;
    this.modelo = modelo;
    this.classe = causa.getClass().getSimpleName();
  }

  public static FalhaChamadaIa de(Throwable causa, String modelo) {
    return new FalhaChamadaIa(ClassificadorFalhaIa.classificar(causa), modelo, causa);
  }

  /** {@code true}: tenta o próximo modelo da cascata. */
  public boolean avanca() {
    return falha.avanca();
  }

  public boolean timeout() {
    return falha.tipo() == ClassificadorFalhaIa.Tipo.TIMEOUT;
  }

  /** {@code true}: erro que não é do serviço de IA (vira "erro interno"). */
  public boolean inesperada() {
    return falha.tipo() == ClassificadorFalhaIa.Tipo.INESPERADA;
  }

  public int status() {
    return falha.status();
  }

  public boolean semProvedor() {
    return falha.semProvedor();
  }

  /** {@code Retry-After} (ms) informado pela OpenRouter, ou -1. */
  public long retryAfterMs() {
    for (Throwable t = getCause(); t != null; t = t.getCause() == t ? null : t.getCause()) {
      if (t instanceof com.openai.errors.OpenAIServiceException servico) {
        try {
          java.util.List<String> valores = servico.headers().values("Retry-After");
          return valores.isEmpty() ? -1 : Long.parseLong(valores.get(0).trim()) * 1000L;
        } catch (RuntimeException e) {
          return -1;
        }
      }
    }
    return -1;
  }

  /** Log sem conteúdo: a mensagem da exceção pode ecoar o prompt ou a resposta da IA. */
  public void logar() {
    if (falha.semProvedor()) {
      LOG.warn(
          "Nenhum provedor com a política de dados exigida para o modelo {} (HTTP {}). Avançando.",
          modelo,
          falha.status());
    } else if (falha.tipo() == ClassificadorFalhaIa.Tipo.INESPERADA) {
      LOG.error("Erro inesperado no chat de IA (modelo {}): {}", modelo, classe);
    } else {
      LOG.warn(
          "Modelo {} falhou no chat (HTTP {}, {}, recuperável={}). {}",
          modelo,
          falha.status(),
          classe,
          falha.avanca(),
          falha.avanca() ? "Avançando." : "Encerrando.");
    }
  }
}
