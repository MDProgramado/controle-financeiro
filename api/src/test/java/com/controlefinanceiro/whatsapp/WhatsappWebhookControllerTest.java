package com.controlefinanceiro.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@ExtendWith(MockitoExtension.class)
class WhatsAppWebhookControllerTest {

  private WhatsappWebhookService mockService;
  private WhatsappWebhookController controller;

  @BeforeEach
  void setUp() {
    mockService = mock(WhatsappWebhookService.class);
    controller = new WhatsappWebhookController(mockService);
  }

  private String calcularAssinatura(String payload, String secret) throws Exception {
    Mac mac = Mac.getInstance("HmacSHA256");
    SecretKeySpec key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    mac.init(key);
    byte[] hmacBytes = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
    StringBuilder sb = new StringBuilder();
    for (byte b : hmacBytes) {
      sb.append(String.format("%02x", b));
    }
    return "sha256=" + sb.toString();
  }

  private String calcularAssinatura(byte[] payload, String secret) throws Exception {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    StringBuilder sb = new StringBuilder("sha256=");
    for (byte b : mac.doFinal(payload)) {
      sb.append(String.format("%02x", b));
    }
    return sb.toString();
  }

  @Test
  @org.junit.jupiter.api.DisplayName(
      "HMAC sobre os bytes ORIGINAIS: corpo que não é UTF-8 válido não invalida assinatura correta")
  void assinaturaSobreOsBytesOriginais() throws Exception {
    String segredo = "test-app-secret-1234567890123456";
    controller.setAppSecret(segredo);
    // "almoço" em ISO-8859-1: o byte 0xE7 não é UTF-8 válido. Decodificar e recodificar o corpo
    // antes do HMAC troca o byte por U+FFFD e a assinatura legítima deixaria de bater.
    byte[] corpo =
        "{\"entry\":[],\"x\":\"almoço\"}".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
    org.springframework.test.web.servlet.MockMvc mvc =
        org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
            .build();

    mvc.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                    "/webhooks/whatsapp")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .header("X-Hub-Signature-256", calcularAssinatura(corpo, segredo))
                .content(corpo))
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

    org.mockito.Mockito.verify(mockService)
        .processarWebhook(
            org.mockito.ArgumentMatchers.contains("\"entry\":[]"),
            org.mockito.ArgumentMatchers.anyString());
  }

  @Test
  @org.junit.jupiter.api.DisplayName("um byte alterado no corpo invalida a assinatura (401)")
  void umByteAlteradoInvalida() throws Exception {
    String segredo = "test-app-secret-1234567890123456";
    controller.setAppSecret(segredo);
    byte[] corpo = "{\"entry\":[]}".getBytes(StandardCharsets.UTF_8);
    String assinatura = calcularAssinatura(corpo, segredo);
    byte[] adulterado = "{\"entry\":[1]}".getBytes(StandardCharsets.UTF_8);
    org.springframework.test.web.servlet.MockMvc mvc =
        org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
            .build();

    mvc.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                    "/webhooks/whatsapp")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .header("X-Hub-Signature-256", assinatura)
                .content(adulterado))
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                .isUnauthorized());
    verifyNoInteractions(mockService);
  }

  @Test
  void webhookSemAssinaturaRetorna401() throws Exception {
    controller.setAppSecret("test-app-secret-1234567890123456");

    String payload = "{\"object\":\"whatsapp_business_account\",\"entry\":[]}";
    ResponseEntity<?> resposta = controller.receber(null, payload.getBytes(StandardCharsets.UTF_8));

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void webhookComAssinaturaInvalidaRetorna401() throws Exception {
    controller.setAppSecret("test-app-secret-1234567890123456");

    String payload = "{\"object\":\"whatsapp_business_account\",\"entry\":[]}";
    ResponseEntity<?> resposta =
        controller.receber("sha256=assinaturainvalida", payload.getBytes(StandardCharsets.UTF_8));

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void webhookComAssinaturaValidaRetorna200() throws Exception {
    controller.setAppSecret("test-app-secret-1234567890123456");

    String payload = "{\"object\":\"whatsapp_business_account\",\"entry\":[]}";
    String assinatura = calcularAssinatura(payload, "test-app-secret-1234567890123456");
    ResponseEntity<?> resposta =
        controller.receber(assinatura, payload.getBytes(StandardCharsets.UTF_8));

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.OK);
  }

  @Test
  void webhookComSegredoVazioRetorna503MesmoComAssinaturaValida() throws Exception {
    controller.setAppSecret("");

    String payload = "{\"object\":\"whatsapp_business_account\",\"entry\":[]}";
    ResponseEntity<?> resposta =
        controller.receber("sha256=qualquercoisa", payload.getBytes(StandardCharsets.UTF_8));

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    verifyNoInteractions(mockService);
  }

  @Test
  void verificacaoSemTokenConfiguradoRetorna503() {
    controller.setVerifyToken("");

    ResponseEntity<?> resposta = controller.verificar("subscribe", "", "challenge-123");

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
  }

  @Test
  void verificacaoComTokenInvalidoRetorna403() {
    controller.setVerifyToken("token-configurado");

    ResponseEntity<?> resposta = controller.verificar("subscribe", "token-errado", "challenge-123");

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
  }

  @Test
  void verificacaoComTokenCorretoRetornaChallenge() {
    controller.setVerifyToken("token-configurado");

    ResponseEntity<?> resposta =
        controller.verificar("subscribe", "token-configurado", "challenge-123");

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(resposta.getBody()).isEqualTo("challenge-123");
  }
}
