package com.controlefinanceiro.ai.springai;

import com.controlefinanceiro.ai.RespostasIa;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Converte o texto do modelo em {@link RespostaAssistente}, de forma leniente e com validação.
 *
 * <ol>
 *   <li>Remove cercas de markdown e qualquer texto fora do primeiro objeto JSON.
 *   <li>Normaliza o que modelos costumam variar: {@code intent}/{@code tipo} em minúsculas e {@code
 *       valor} numérico em vez de texto.
 *   <li>Converte com o {@link BeanOutputConverter} do Spring AI e valida com Bean Validation; cada
 *       valor de proposta precisa ser positivo pelo parse atual (BR/US).
 * </ol>
 *
 * Falha devolve uma mensagem curta, usada na nova tentativa pedida ao modelo.
 */
@Component
public class ConversorRespostaAssistente {

  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  /** Resultado da conversão: a resposta válida ou o erro de formato. */
  public record Resultado(RespostaAssistente resposta, String erro) {
    public boolean ok() {
      return resposta != null;
    }
  }

  private final BeanOutputConverter<RespostaAssistente> conversor =
      new BeanOutputConverter<>(RespostaAssistente.class);
  private final Validator validator;

  public ConversorRespostaAssistente(Validator validator) {
    this.validator = validator;
  }

  /** Instruções de formato (JSON Schema) para o system prompt. */
  public String formato() {
    return conversor.getFormat();
  }

  public Resultado converter(String texto) {
    String json = extrairObjeto(texto);
    if (json == null) {
      return new Resultado(null, "a resposta não contém um objeto JSON");
    }
    RespostaAssistente resposta;
    try {
      resposta = conversor.convert(normalizar(MAPPER.readTree(json)));
    } catch (RuntimeException e) {
      return new Resultado(null, "o JSON não segue o formato pedido");
    }
    if (resposta == null) {
      return new Resultado(null, "o JSON está vazio");
    }
    Set<ConstraintViolation<RespostaAssistente>> violacoes = validator.validate(resposta);
    if (!violacoes.isEmpty()) {
      String detalhe =
          violacoes.stream()
              .sorted(Comparator.comparing(v -> v.getPropertyPath().toString()))
              .map(v -> v.getPropertyPath() + " " + v.getMessage())
              .limit(3)
              .collect(Collectors.joining("; "));
      return new Resultado(null, "campos inválidos: " + detalhe);
    }
    if (resposta.propostas() != null) {
      for (RespostaAssistente.PropostaIa p : resposta.propostas()) {
        BigDecimal valor = RespostasIa.parseValor(p.valor());
        if (valor == null || valor.signum() <= 0) {
          return new Resultado(null, "valor inválido na proposta: use um número positivo");
        }
      }
    }
    return new Resultado(resposta, null);
  }

  /** Remove cercas ```json e devolve do primeiro '{' ao último '}' (null se não houver). */
  static String extrairObjeto(String texto) {
    if (texto == null) {
      return null;
    }
    String t = texto.replaceAll("(?s)```(?:json|JSON)?", "").trim();
    int inicio = t.indexOf('{');
    int fim = t.lastIndexOf('}');
    return inicio < 0 || fim <= inicio ? null : t.substring(inicio, fim + 1);
  }

  private static String normalizar(JsonNode no) {
    if (no instanceof ObjectNode raiz) {
      maiusculo(raiz, "intent");
      JsonNode propostas = raiz.path("propostas");
      if (propostas.isArray()) {
        for (JsonNode p : propostas) {
          if (p instanceof ObjectNode proposta) {
            maiusculo(proposta, "tipo");
            JsonNode valor = proposta.path("valor");
            if (valor.isNumber()) {
              proposta.put("valor", valor.decimalValue().toPlainString());
            }
          }
        }
      }
    }
    return MAPPER.writeValueAsString(no);
  }

  private static void maiusculo(ObjectNode no, String campo) {
    JsonNode valor = no.path(campo);
    if (valor.isString()) {
      no.put(campo, valor.asString().trim().toUpperCase(Locale.ROOT));
    }
  }
}
