package com.controlefinanceiro.whatsapp;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Repositório de {@link WhatsappMensagemProcessada}. Garante idempotência por message_id. */
@Repository
public interface WhatsappMensagemProcessadaRepository
    extends JpaRepository<WhatsappMensagemProcessada, Long> {

  /** Resultado gravado ao reservar a mensagem, antes de qualquer processamento. */
  String EM_PROCESSAMENTO = "EM_PROCESSAMENTO";

  Optional<WhatsappMensagemProcessada> findByMessageId(String messageId);

  boolean existsByMessageId(String messageId);

  /**
   * Reserva a mensagem para ESTE processamento, na constraint UNIQUE de message_id: 1 = reservada
   * agora; 0 = outra entrega da mesma mensagem já reservou (está sendo ou já foi processada).
   * Atômico no banco: duas entregas concorrentes nunca reservam as duas.
   */
  @Transactional
  @Modifying
  @Query(
      value =
          "INSERT INTO whatsapp_mensagem_processada AS m (message_id, resultado, processada_em)"
              + " VALUES (:messageId, '"
              + EM_PROCESSAMENTO
              + "', now()) ON CONFLICT (message_id) DO UPDATE SET processada_em = now()"
              // Reserva órfã (o processo morreu no meio): retoma depois de 10 minutos.
              + " WHERE m.resultado = '"
              + EM_PROCESSAMENTO
              + "' AND m.processada_em < now() - interval '10 minutes'",
      nativeQuery = true)
  int reservar(@Param("messageId") String messageId);

  /**
   * Grava (ou atualiza) o resultado final da mensagem. Não apaga um FALHA_ENVIO já registrado pelo
   * envio (assíncrono), que pode terminar antes.
   */
  @Transactional
  @Modifying
  @Query(
      value =
          "INSERT INTO whatsapp_mensagem_processada AS m (message_id, resultado, processada_em)"
              + " VALUES (:messageId, :resultado, now())"
              + " ON CONFLICT (message_id) DO UPDATE SET resultado = EXCLUDED.resultado"
              + " WHERE m.resultado IS DISTINCT FROM 'FALHA_ENVIO'"
              + " OR EXCLUDED.resultado = 'FALHA_ENVIO'",
      nativeQuery = true)
  int registrarResultado(
      @Param("messageId") String messageId, @Param("resultado") String resultado);
}
