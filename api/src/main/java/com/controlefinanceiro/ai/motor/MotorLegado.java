package com.controlefinanceiro.ai.motor;

import com.controlefinanceiro.ai.AiResponse;
import com.controlefinanceiro.ai.AiService;
import com.controlefinanceiro.importacao.IaExtracaoService;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Motor atual (AiClient + protocolo de pipes + FerramentaRegistry): só delega, sem mudança de
 * comportamento. Fica disponível pela flag mesmo depois da troca de motor.
 */
@Component
public class MotorLegado implements MotorIa {

  public static final String NOME = "legado";

  private final AiService aiService;
  private final IaExtracaoService extracaoService;

  public MotorLegado(AiService aiService, IaExtracaoService extracaoService) {
    this.aiService = aiService;
    this.extracaoService = extracaoService;
  }

  @Override
  public String nome() {
    return NOME;
  }

  @Override
  public AiResponse responder(
      String sessionId, String empresaId, String usuarioId, String mensagem) {
    return aiService.processar(sessionId, empresaId, usuarioId, mensagem);
  }

  @Override
  public IaExtracaoService.ResultadoExtracao extrair(
      String textoSanitizado, List<String> categoriasTenant, String empresaId, Long usuarioId) {
    return extracaoService.extrair(textoSanitizado, categoriasTenant, empresaId, usuarioId);
  }
}
