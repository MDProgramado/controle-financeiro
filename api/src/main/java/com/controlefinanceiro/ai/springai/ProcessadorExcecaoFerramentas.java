package com.controlefinanceiro.ai.springai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;
import org.springframework.stereotype.Component;

/**
 * Exceção dentro de uma ferramenta nunca chega ao modelo: ele recebe só uma mensagem genérica (sem
 * stack trace, SQL ou dado de outro tenant). O log registra apenas o nome da ferramenta e a classe
 * da exceção — a mensagem pode ecoar SQL ou conteúdo. Substitui o processador padrão do Spring AI
 * (a autoconfiguração usa {@code @ConditionalOnMissingBean}).
 */
@Component
public class ProcessadorExcecaoFerramentas implements ToolExecutionExceptionProcessor {

  public static final String MENSAGEM_GENERICA = "não foi possível calcular agora";

  private static final Logger LOG = LoggerFactory.getLogger(ProcessadorExcecaoFerramentas.class);

  @Override
  public String process(ToolExecutionException exception) {
    Throwable causa = exception.getCause() != null ? exception.getCause() : exception;
    String ferramenta =
        exception.getToolDefinition() != null ? exception.getToolDefinition().name() : "?";
    LOG.warn("Falha na ferramenta {}: {}", ferramenta, causa.getClass().getSimpleName());
    return MENSAGEM_GENERICA;
  }
}
