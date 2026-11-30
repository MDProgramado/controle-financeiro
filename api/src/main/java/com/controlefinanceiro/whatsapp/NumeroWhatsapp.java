package com.controlefinanceiro.whatsapp;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Normalização do remetente do webhook. A Meta manda o {@code from} (wa_id) só com dígitos, sem
 * "+", e, para muitos celulares do Brasil, sem o 9 depois do DDD (o número antigo, de 8 dígitos). O
 * cadastro guarda o E.164 com "+" e o número como o usuário digitou. A busca exata nunca casava.
 */
public final class NumeroWhatsapp {

  private static final Logger LOG = LoggerFactory.getLogger(NumeroWhatsapp.class);

  private NumeroWhatsapp() {}

  /**
   * Formas E.164 possíveis do remetente, a original primeiro: "+" + dígitos e, para celular do
   * Brasil (55 + DDD + 8 ou 9 dígitos), também a forma com e sem o 9 depois do DDD.
   */
  public static List<String> candidatos(String from) {
    if (from == null) {
      return List.of();
    }
    String digitos = from.replaceAll("\\D", "");
    if (digitos.isEmpty()) {
      return List.of();
    }
    LinkedHashSet<String> candidatos = new LinkedHashSet<>();
    candidatos.add("+" + digitos);
    if (digitos.startsWith("55")) {
      String ddd = digitos.substring(2, Math.min(4, digitos.length()));
      String assinante = digitos.length() > 4 ? digitos.substring(4) : "";
      // Só na faixa móvel antiga (6 a 9): é a única em que a Meta omite o 9. Fora dela, a
      // variante viraria outro número (um fixo, ou o celular de outra pessoa).
      if (assinante.length() == 9
          && assinante.charAt(0) == '9'
          && faixaMovel(assinante.charAt(1))) {
        candidatos.add("+55" + ddd + assinante.substring(1));
      } else if (assinante.length() == 8 && faixaMovel(assinante.charAt(0))) {
        candidatos.add("+55" + ddd + "9" + assinante);
      }
    }
    return List.copyOf(candidatos);
  }

  /**
   * Escolhe o telefone entre os encontrados pelos candidatos: único, ou o único verificado e ativo.
   * Se continuar ambíguo, nenhum (e WARN, com o número mascarado).
   */
  public static Optional<UsuarioTelefone> escolher(List<UsuarioTelefone> encontrados, String from) {
    if (encontrados == null || encontrados.isEmpty()) {
      return Optional.empty();
    }
    if (encontrados.size() == 1) {
      return Optional.of(encontrados.get(0));
    }
    List<UsuarioTelefone> validos = new ArrayList<>();
    for (UsuarioTelefone t : encontrados) {
      if (t.isVerificado() && t.isAtivo()) {
        validos.add(t);
      }
    }
    if (validos.size() == 1) {
      return Optional.of(validos.get(0));
    }
    LOG.warn(
        "Remetente do WhatsApp ambíguo: {} telefones cadastrados casam com {} ({} verificados e"
            + " ativos). Mensagem rejeitada.",
        encontrados.size(),
        mascarar(from),
        validos.size());
    return Optional.empty();
  }

  private static boolean faixaMovel(char digito) {
    return digito >= '6' && digito <= '9';
  }

  /** Máscara para log: nunca o número completo. */
  static String mascarar(String numero) {
    String d = numero == null ? "" : numero.replaceAll("\\D", "");
    return d.length() < 8 ? "***" : d.substring(0, 4) + "****" + d.substring(d.length() - 4);
  }
}
