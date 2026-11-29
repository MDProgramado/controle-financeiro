package com.controlefinanceiro.ai.motor;

import com.controlefinanceiro.ai.AiResponse;
import com.controlefinanceiro.importacao.IaExtracaoService;
import java.util.List;

/**
 * Motor de IA da aplicação, escolhido pela flag {@code ai.motor} ({@code legado} | {@code
 * spring-ai}). O contrato de saída é o mesmo nos dois motores ({@link AiResponse} e {@link
 * IaExtracaoService.ResultadoExtracao}).
 */
public interface MotorIa {

  /** Nome do motor, igual ao valor da flag {@code ai.motor}. */
  String nome();

  /** Responde a uma mensagem do chat (tenant e usuário vêm do JWT, nunca do body). */
  AiResponse responder(String sessionId, String empresaId, String usuarioId, String mensagem);

  /** Extrai lançamentos do texto já sanitizado de um PDF, registrando o uso para o usuário. */
  IaExtracaoService.ResultadoExtracao extrair(
      String textoSanitizado, List<String> categoriasTenant, String empresaId, Long usuarioId);
}
