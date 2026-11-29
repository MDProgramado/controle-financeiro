package com.controlefinanceiro.ai.motor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.ai.AiResponse;
import com.controlefinanceiro.ai.AiService;
import com.controlefinanceiro.importacao.IaExtracaoService;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Fase 2: flag ai.motor e o MotorLegado, que só delega para o código atual. */
class MotorIaTest {

  @Test
  @DisplayName("MotorLegado.responder delega para AiService.processar com os mesmos argumentos")
  void legadoResponderDelega() {
    AiService aiService = mock(AiService.class);
    AiResponse esperado = new AiResponse("consulta", "ok", List.of(), null, List.of(), List.of());
    when(aiService.processar("s", "1", "7", "oi")).thenReturn(esperado);

    MotorLegado motor = new MotorLegado(aiService, mock(IaExtracaoService.class));

    assertThat(motor.responder("s", "1", "7", "oi")).isSameAs(esperado);
    assertThat(motor.nome()).isEqualTo("legado");
  }

  @Test
  @DisplayName("MotorLegado.extrair delega para IaExtracaoService.extrair (com registro de uso)")
  void legadoExtrairDelega() {
    IaExtracaoService extracao = mock(IaExtracaoService.class);
    IaExtracaoService.ResultadoExtracao esperado = mock(IaExtracaoService.ResultadoExtracao.class);
    when(extracao.extrair("texto", List.of("Lazer"), "1", 7L)).thenReturn(esperado);

    MotorLegado motor = new MotorLegado(mock(AiService.class), extracao);

    assertThat(motor.extrair("texto", List.of("Lazer"), "1", 7L)).isSameAs(esperado);
    verify(extracao).extrair("texto", List.of("Lazer"), "1", 7L);
  }

  @Test
  @DisplayName("ai.motor: padrão e 'legado' escolhem o legado; valor inválido falha ao subir")
  void selecaoPelaFlag() {
    MotorLegado legado = new MotorLegado(mock(AiService.class), mock(IaExtracaoService.class));
    MotorSpringAi springAi = mock(MotorSpringAi.class);

    assertThat(MotorIaConfig.selecionar("legado", legado, springAi)).isSameAs(legado);
    assertThat(MotorIaConfig.selecionar(" LEGADO ", legado, springAi)).isSameAs(legado);
    assertThat(MotorIaConfig.selecionar(null, legado, springAi)).isSameAs(legado);
    assertThatThrownBy(() -> MotorIaConfig.selecionar("gpt", legado, springAi))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("ai.motor")
        .hasMessageContaining("legado")
        .hasMessageContaining("spring-ai");
  }

  @Test
  @DisplayName("ai.motor=spring-ai seleciona o MotorSpringAi (fase 4)")
  void springAiSelecionado() {
    MotorLegado legado = new MotorLegado(mock(AiService.class), mock(IaExtracaoService.class));
    MotorSpringAi springAi = mock(MotorSpringAi.class);

    assertThat(MotorIaConfig.selecionar("spring-ai", legado, springAi)).isSameAs(springAi);
    assertThat(MotorIaConfig.selecionar(" Spring-AI ", legado, springAi)).isSameAs(springAi);
  }
}
