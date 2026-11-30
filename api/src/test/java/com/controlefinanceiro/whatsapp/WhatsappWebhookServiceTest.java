package com.controlefinanceiro.whatsapp;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.ai.AiRateLimiter;
import com.controlefinanceiro.ai.motor.MotorIa;
import com.controlefinanceiro.common.LimiteIaExcedidoException;
import com.controlefinanceiro.dashboard.DashboardService;
import com.controlefinanceiro.empresa.Empresa;
import com.controlefinanceiro.usuario.Usuario;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Webhook sem Spring (sem o proxy do @Async): roda síncrono, com o motor e o envio simulados. */
class WhatsappWebhookServiceTest {

  private static final String FROM = "5571999888777";

  private UsuarioTelefoneRepository telefoneRepository;
  private WhatsappMensagemProcessadaRepository mensagemRepository;
  private WhatsappEnvioService envioService;
  private MotorIa motor;
  private AiRateLimiter rateLimiter;
  private WhatsappWebhookService service;

  @BeforeEach
  void preparar() {
    telefoneRepository = mock(UsuarioTelefoneRepository.class);
    mensagemRepository = mock(WhatsappMensagemProcessadaRepository.class);
    envioService = mock(WhatsappEnvioService.class);
    motor = mock(MotorIa.class);
    rateLimiter = mock(AiRateLimiter.class);
    when(mensagemRepository.reservar(anyString())).thenReturn(1);
    when(telefoneRepository.buscarRemetente(FROM)).thenReturn(Optional.of(telefoneVerificado()));
    service =
        new WhatsappWebhookService(
            telefoneRepository,
            mensagemRepository,
            envioService,
            motor,
            mock(CategoriaDaProposta.class),
            mock(DashboardService.class),
            mock(WhatsappConfirmacaoService.class),
            rateLimiter,
            new com.controlefinanceiro.common.Relogio());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"audio", "image", "video", "document", "sticker", "location", "unsupported"})
  @DisplayName("mensagem que não é texto: orienta a escrever e registra TIPO_NAO_SUPORTADO")
  void tipoNaoSuportado(String tipo) {
    String payload =
        ("{\"entry\":[{\"changes\":[{\"value\":{\"messages\":[{\"id\":\"wamid-%s\","
                + "\"from\":\"%s\",\"type\":\"%s\",\"%s\":{\"id\":\"midia-1\"}}]}}]}]}")
            .formatted(tipo, FROM, tipo, tipo);

    service.processarWebhook(payload, "sig");

    verify(envioService)
        .enviarTexto(
            eq(FROM),
            eq(
                "Por enquanto eu entendo só mensagens de texto. Escreva, por exemplo: gastei 50 no"
                    + " mercado."),
            eq("wamid-" + tipo));
    verify(mensagemRepository).registrarResultado("wamid-" + tipo, "TIPO_NAO_SUPORTADO");
    verify(motor, never()).responder(any(), any(), any(), any());
  }

  @Test
  @DisplayName("acima do limite de IA: resposta amigável, LIMITE_IA e o motor não é chamado")
  void limiteDeIa() {
    doThrow(new LimiteIaExcedidoException("Muitas mensagens em pouco tempo. Aguarde um minuto."))
        .when(rateLimiter)
        .verificar(2L);

    service.processarWebhook(payloadTexto("wamid-limite", "gastei 50 no mercado"), "sig");

    verify(rateLimiter).verificar(2L);
    verify(envioService).enviarTexto(eq(FROM), contains("Aguarde um minuto"), eq("wamid-limite"));
    verify(mensagemRepository).registrarResultado("wamid-limite", "LIMITE_IA");
    verify(motor, never()).responder(any(), any(), any(), any());
  }

  @Test
  @DisplayName("mensagem sem from (só BSUID): registra SEM_REMETENTE e não envia nada")
  void semFrom() {
    String payload =
        "{\"entry\":[{\"changes\":[{\"value\":{\"messages\":[{\"id\":\"wamid-bsuid\","
            + "\"from_user_id\":\"BR.123\",\"type\":\"text\",\"text\":{\"body\":\"oi\"}}]}}]}]}";

    service.processarWebhook(payload, "sig");

    verify(mensagemRepository).registrarResultado("wamid-bsuid", "SEM_REMETENTE");
    org.mockito.Mockito.verifyNoInteractions(envioService);
  }

  @Test
  @DisplayName("erro inesperado no processamento: registra ERRO e avisa o usuário")
  void erroInesperadoAvisaOUsuario() {
    when(telefoneRepository.buscarRemetente(FROM)).thenThrow(new IllegalStateException("banco"));

    service.processarWebhook(payloadTexto("wamid-erro", "gastei 50"), "sig");

    verify(mensagemRepository).registrarResultado("wamid-erro", "ERRO");
    verify(envioService)
        .enviarTexto(eq(FROM), contains("Não consegui processar"), eq("wamid-erro"));
  }

  @Test
  @DisplayName("confirmação (sim/não) não consome o limite de IA")
  void confirmacaoNaoConsomeLimite() {
    service.processarWebhook(payloadTexto("wamid-sim", "sim"), "sig");

    verify(rateLimiter, never()).verificar(any());
  }

  private static String payloadTexto(String messageId, String texto) {
    return ("{\"entry\":[{\"changes\":[{\"value\":{\"messages\":[{\"id\":\"%s\",\"from\":\"%s\","
            + "\"type\":\"text\",\"text\":{\"body\":\"%s\"}}]}}]}]}")
        .formatted(messageId, FROM, texto);
  }

  private static UsuarioTelefone telefoneVerificado() {
    Empresa empresa = new Empresa();
    empresa.setId(1L);
    Usuario usuario = new Usuario();
    usuario.setId(2L);
    usuario.setEmpresa(empresa);
    usuario.setAtivo(true);
    UsuarioTelefone t = new UsuarioTelefone();
    t.setId(10L);
    t.setUsuario(usuario);
    t.setEmpresa(empresa);
    t.setNumeroE164("+" + FROM);
    t.setAtivo(true);
    t.setVerificadoEm(OffsetDateTime.now());
    return t;
  }
}
