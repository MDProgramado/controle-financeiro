package com.controlefinanceiro.importacao;

import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sanitização de dados pessoais antes de qualquer envio à OpenRouter.
 *
 * <p>Máscaras aplicadas: CPF, CNPJ e números de cartão (13–19 dígitos, mantendo apenas os 4
 * últimos). Nunca falha por conteúdo estranho.
 */
public final class SanitizadorTexto {

  private SanitizadorTexto() {}

  private static final String TEXTO_REMOVIDO = "[dados removidos]";

  private static final Pattern CPF = Pattern.compile("\\b\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2}\\b");
  private static final Pattern CNPJ =
      Pattern.compile("\\b\\d{2}\\.\\d{3}\\.\\d{3}/\\d{4}-\\d{2}\\b");

  private static final String MASCARA_CPF = "***.***.***-**";
  private static final String MASCARA_CNPJ = "**.***.***/****-**";

  // Linha digitável de boleto/convênio: só números, mas não é dado pessoal. Entra como primeira
  // alternativa dos padrões abaixo para ser consumida inteira e sair intacta.
  private static final String BOLETO =
      "(?<!\\d)\\d{5}\\.?\\d{5} +\\d{5}\\.?\\d{6} +\\d{5}\\.?\\d{6} +\\d +\\d{14}(?!\\d)"
          + "|(?<!\\d)\\d{11}[- ]?\\d(?: +\\d{11}[- ]?\\d){3}(?!\\d)";
  private static final String DATA =
      "(?<!\\d)(?:\\d{4}-(?:0[1-9]|1[0-2])-\\d{2}|\\d{2}-(?:0[1-9]|1[0-2])-\\d{4})(?!\\d)";

  // Documento sem pontuação (grupo 1), validado pelo dígito verificador. Não pode ser pedaço de
  // um número maior, de um código alfanumérico nem de um valor com casas decimais.
  private static final Pattern CPF_CRU = documentoCru("\\d{9}-?\\d{2}");
  private static final Pattern CNPJ_CRU = documentoCru("\\d{8}/?\\d{4}-?\\d{2}");

  // Sequências de 13 a 19 dígitos (possivelmente com traços/espaços entre blocos),
  // típicas de números de cartão de crédito e similares. Datas seguidas não contam: elas são
  // consumidas antes e interrompem a sequência.
  private static final Pattern CARTAO =
      Pattern.compile(BOLETO + "|" + DATA + "|\\b\\d(?:(?!" + DATA + ")[\\d\\- ]){11,17}\\d\\b");

  private static Pattern documentoCru(String digitos) {
    return Pattern.compile(
        BOLETO
            + "|(?:(?<![\\p{L}\\d])|(?<=(?i:cpf|cnpj)))(?<!\\d[.,])("
            + digitos
            + ")(?![\\p{L}\\d])(?![.,]\\d)");
  }

  /**
   * Retorna o texto com dados sensíveis substituídos por máscara.
   *
   * <p>Qualquer problema de padrão remove o conteúdo — a sanitização nunca derruba o fluxo nem
   * devolve dados sensíveis.
   */
  public static String sanitizar(String texto) {
    return sanitizar(
        texto,
        conteudo ->
            mascararCru(CPF.matcher(conteudo).replaceAll(MASCARA_CPF), CPF_CRU, 11, MASCARA_CPF),
        conteudo ->
            mascararCru(CNPJ.matcher(conteudo).replaceAll(MASCARA_CNPJ), CNPJ_CRU, 9, MASCARA_CNPJ),
        SanitizadorTexto::mascararCartoes);
  }

  private static String mascararCru(String texto, Pattern padrao, int pesoMaximo, String mascara) {
    return padrao
        .matcher(texto)
        .replaceAll(
            achado ->
                achado.group(1) != null && digitosValidos(achado.group(1), pesoMaximo)
                    ? mascara
                    : Matcher.quoteReplacement(achado.group()));
  }

  /** Confere os dois dígitos verificadores (módulo 11; peso até 11 no CPF e até 9 no CNPJ). */
  private static boolean digitosValidos(String documento, int pesoMaximo) {
    String digitos = documento.replaceAll("\\D", "");
    if (digitos.chars().distinct().count() == 1) {
      return false; // 00000000000, 11111111111...: passam na conta, mas não existem
    }
    for (int posicao = digitos.length() - 2; posicao < digitos.length(); posicao++) {
      int soma = 0;
      int peso = 2;
      for (int i = posicao - 1; i >= 0; i--) {
        soma += (digitos.charAt(i) - '0') * peso;
        peso = peso == pesoMaximo ? 2 : peso + 1;
      }
      int resto = soma % 11;
      if (digitos.charAt(posicao) - '0' != (resto < 2 ? 0 : 11 - resto)) {
        return false;
      }
    }
    return true;
  }

  static String sanitizar(
      String texto,
      UnaryOperator<String> cpf,
      UnaryOperator<String> cnpj,
      UnaryOperator<String> cartao) {
    if (texto == null) {
      return null;
    }
    try {
      return cartao.apply(cnpj.apply(cpf.apply(texto)));
    } catch (RuntimeException e) {
      return TEXTO_REMOVIDO;
    }
  }

  private static String mascararCartoes(String texto) {
    Matcher matcher = CARTAO.matcher(texto);
    StringBuilder sb = new StringBuilder();
    int fimAnterior = 0;
    while (matcher.find()) {
      String bloco = matcher.group();
      String soDigitos = bloco.replaceAll("[^\\d]", "");
      // Ignora sequências curtas demais (datas isoladas, CEP, etc.) que
      // acasalmente batam no intervalo 13-19 com separadores, e os boletos (47+ dígitos).
      if (soDigitos.length() < 13 || soDigitos.length() > 19) {
        continue;
      }
      String ultimos = soDigitos.substring(Math.max(0, soDigitos.length() - 4));
      String mascarado = "****".repeat(Math.max(0, (soDigitos.length() - 4) / 4)) + ultimos;
      // Ajusta o tamanho da máscara para bater com o bloco original (aproximado).
      sb.append(texto, fimAnterior, matcher.start());
      sb.append(mascarado);
      fimAnterior = matcher.end();
    }
    sb.append(texto, fimAnterior, texto.length());
    return sb.toString();
  }
}
