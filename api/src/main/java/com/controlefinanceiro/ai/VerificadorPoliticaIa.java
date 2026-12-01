package com.controlefinanceiro.ai;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Smoke check opcional ({@code ai.openrouter.verificar-politica-na-inicializacao}, padrão false):
 * depois que a aplicação sobe, faz uma chamada mínima a cada modelo da cascata do chat com a
 * política de dados e loga WARN para os que não têm provedor compatível. Roda numa thread à parte e
 * engole qualquer erro: nunca impede a aplicação de subir nem atrasa o readiness.
 */
@Component
public class VerificadorPoliticaIa {

  private static final Logger LOG = LoggerFactory.getLogger(VerificadorPoliticaIa.class);

  private final AiClient aiClient;
  private final boolean habilitado;

  public VerificadorPoliticaIa(
      AiClient aiClient,
      @Value("${ai.openrouter.verificar-politica-na-inicializacao:false}") boolean habilitado) {
    this.aiClient = aiClient;
    this.habilitado = habilitado;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void aoIniciar() {
    if (!habilitado) {
      return;
    }
    iniciarEmSegundoPlano();
  }

  /** Dispara a verificação numa thread virtual e a devolve ({@code null} se não iniciou). */
  Thread iniciarEmSegundoPlano() {
    try {
      return Thread.ofVirtual().name("verifica-politica-ia").start(this::verificar);
    } catch (RuntimeException e) {
      LOG.warn(
          "Verificação da política de dados da IA não iniciou: {}", e.getClass().getSimpleName());
      return null;
    }
  }

  /** Verifica todos os modelos; devolve os que não têm provedor com a política. Nunca lança. */
  public List<String> verificar() {
    List<String> semProvedor = new ArrayList<>();
    List<String> modelos;
    try {
      modelos = aiClient.modelosDaCascata();
    } catch (RuntimeException e) {
      LOG.warn("Verificação da política de dados da IA falhou: {}", e.getClass().getSimpleName());
      return semProvedor;
    }
    for (String modelo : modelos) {
      AiClient.ResultadoVerificacao resultado;
      try {
        resultado = aiClient.verificarPolitica(modelo);
      } catch (RuntimeException e) {
        resultado = AiClient.ResultadoVerificacao.INDETERMINADO;
      }
      if (resultado == AiClient.ResultadoVerificacao.SEM_PROVEDOR) {
        semProvedor.add(modelo);
        LOG.warn(
            "Modelo {} sem provedor compatível com a política de dados (data_collection/zdr)."
                + " A cascata vai pular este modelo; ajuste ai.openrouter.modelos.",
            modelo);
      } else if (resultado == AiClient.ResultadoVerificacao.INDETERMINADO) {
        LOG.info("Não foi possível verificar a política de dados do modelo {}.", modelo);
      }
    }
    return semProvedor;
  }
}
