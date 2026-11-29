package com.controlefinanceiro.whatsapp;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Webhook público da Meta Cloud API (WhatsApp).
 *
 * <p>GET /webhooks/whatsapp — responde o desafio de verificação da Meta (hub.verify_token). POST
 * /webhooks/whatsapp — valida X-Hub-Signature-256 com o app secret, processa as mensagens e
 * responde 200 à Meta em até 5 segundos (processamento pesado em fila assíncrona).
 *
 * <p>Este controller NÃO contém lógica de negócio — apenas delega ao {@link
 * WhatsappWebhookService}, que chama os mesmos services do site.
 */
@RestController
public class WhatsappWebhookController {

  private final WhatsappWebhookService webhookService;

  @Value("${whatsapp.verify.token:}")
  private String verifyToken;

  @Value("${whatsapp.app.secret:}")
  private String appSecret;

  public WhatsappWebhookController(WhatsappWebhookService webhookService) {
    this.webhookService = webhookService;
  }

  public void setAppSecret(String appSecret) {
    this.appSecret = appSecret;
  }

  public void setVerifyToken(String verifyToken) {
    this.verifyToken = verifyToken;
  }

  /**
   * Desafio de verificação da Meta. Retorna hub.challenge se hub.verify_token coincidir com o token
   * configurado na env var WHATSAPP_VERIFY_TOKEN.
   */
  @GetMapping("/webhooks/whatsapp")
  public ResponseEntity<?> verificar(
      @RequestParam(name = "hub.mode", required = false) String mode,
      @RequestParam(name = "hub.verify_token", required = false) String token,
      @RequestParam(name = "hub.challenge", required = false) String challenge) {

    if (verifyToken == null || verifyToken.isBlank()) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body("Verificação do WhatsApp não configurada");
    }
    if ("subscribe".equals(mode) && verifyToken.equals(token)) {
      return ResponseEntity.ok(challenge);
    }
    return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Token de verificação inválido");
  }

  /**
   * Recebe mensagens da Meta. Valida a assinatura HMAC-SHA256 antes de processar.
   *
   * <p>O corpo chega como {@code byte[]}: a Meta assina os bytes exatos que enviou, e decodificar
   * para String antes do HMAC (e recodificar) pode alterar bytes e invalidar uma assinatura
   * legítima. Só depois de validar o corpo vira String (UTF-8).
   *
   * @param signature valor do header X-Hub-Signature-256 (formato sha256=<hex>)
   * @param corpo corpo bruto da requisição (JSON da Meta), byte a byte
   * @return 200 sempre que a assinatura for válida (mesmo em caso de erro interno, para a Meta não
   *     reenviar); 401 se a assinatura for inválida; 503 se o app secret não estiver configurado
   */
  @PostMapping("/webhooks/whatsapp")
  public ResponseEntity<?> receber(
      @RequestHeader(name = "X-Hub-Signature-256", required = false) String signature,
      @RequestBody byte[] corpo) {

    if (appSecret == null || appSecret.isBlank()) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body("Webhook do WhatsApp não configurado");
    }
    if (!validarAssinatura(signature, corpo)) {
      // Assinatura inválida: 401, nada processado
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Assinatura inválida");
    }

    // Processamento assíncrono: responde 200 imediatamente à Meta
    webhookService.processarWebhook(new String(corpo, StandardCharsets.UTF_8), signature);
    return ResponseEntity.ok().build();
  }

  /**
   * Valida a assinatura HMAC-SHA256 da Meta sobre os bytes originais do corpo, com comparação em
   * tempo constante ({@link MessageDigest#isEqual}).
   */
  private boolean validarAssinatura(String signature, byte[] corpo) {
    if (signature == null || corpo == null || appSecret == null || appSecret.isBlank()) {
      return false;
    }
    byte[] esperado;
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      esperado = ("sha256=" + bytesToHex(mac.doFinal(corpo))).getBytes(StandardCharsets.US_ASCII);
    } catch (NoSuchAlgorithmException | InvalidKeyException e) {
      return false;
    }
    return MessageDigest.isEqual(esperado, signature.getBytes(StandardCharsets.US_ASCII));
  }

  private static String bytesToHex(byte[] bytes) {
    StringBuilder sb = new StringBuilder();
    for (byte b : bytes) {
      sb.append(String.format("%02x", b));
    }
    return sb.toString();
  }
}
