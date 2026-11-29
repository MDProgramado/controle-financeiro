package com.controlefinanceiro.ai;

import com.controlefinanceiro.ai.tools.FerramentaChamadaParser;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Protocolo de pipes do motor legado ({@code LANCAMENTO|}, {@code CONSULTA|}, {@code
 * ESCLARECIMENTO|} e {@code FERRAMENTA|}): interpretação do texto do modelo em {@link AiResponse}.
 * Usado pelo {@link AiService} e pela conversão de histórico entre os motores ({@link
 * HistoricoIa}).
 */
public final class ProtocoloLegado {

  private static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");
  private static final String[] PREFIXOS = {
    "LANCAMENTO|", "CONSULTA|", "ESCLARECIMENTO|", "FERRAMENTA|"
  };

  private ProtocoloLegado() {}

  /** Resultado da interpretação: a resposta e se alguma linha do protocolo foi reconhecida. */
  private record Interpretacao(AiResponse resposta, boolean reconhecida) {}

  /**
   * Interpreta o texto bruto da IA. Aceita várias linhas: cada linha {@code LANCAMENTO|...} vira
   * uma proposta; uma linha {@code CONSULTA|...} ou {@code ESCLARECIMENTO|...} define os demais
   * intents. Texto sem protocolo vira esclarecimento com o próprio texto.
   */
  public static AiResponse interpretar(String texto) {
    return interpretarComStatus(texto).resposta();
  }

  /**
   * Só a parte reconhecida do protocolo: proposta válida, consulta ou esclarecimento. Vazio quando
   * nada no texto é uma resposta do protocolo (ex.: só uma chamada de ferramenta ou linha
   * inválida).
   */
  public static Optional<AiResponse> reconhecer(String texto) {
    Interpretacao i = interpretarComStatus(texto);
    return i.reconhecida() ? Optional.of(i.resposta()) : Optional.empty();
  }

  /** Alguma linha começa com um prefixo do protocolo (após limpar markdown e rótulos). */
  public static boolean temLinhaDoProtocolo(String texto) {
    if (texto == null || texto.isBlank()) {
      return false;
    }
    for (String linha : texto.split("\\R")) {
      String l = sanitizarLinha(linha);
      for (String prefixo : PREFIXOS) {
        if (l.startsWith(prefixo)) {
          return true;
        }
      }
    }
    return false;
  }

  private static Interpretacao interpretarComStatus(String texto) {
    if (texto == null || texto.isBlank()) {
      return new Interpretacao(
          new AiResponse(
              "esclarecimento",
              "Não entendi. Pode repetir?",
              List.of(),
              null,
              List.of(),
              List.of("Tentar novamente", "Falar com atendente")),
          false);
    }

    String t = texto.trim();
    List<AiResponse.AiPropostaLancamento> propostas = new ArrayList<>();
    StringBuilder consultaCorpo = null;
    StringBuilder esclarecimentoBloco = null;
    StringBuilder textoLivre = new StringBuilder();
    String modo = null;

    for (String linha : t.split("\\R")) {
      String l = sanitizarLinha(linha);
      if (l.isEmpty()) {
        continue;
      }
      if (l.startsWith("LANCAMENTO|")) {
        modo = null;
        AiResponse.AiPropostaLancamento p = parseLancamento(l);
        if (p != null && !RespostasIa.contemProposta(propostas, p)) {
          propostas.add(p);
        }
      } else if (l.startsWith("CONSULTA|")) {
        if (consultaCorpo == null) {
          consultaCorpo = new StringBuilder(l.substring("CONSULTA|".length()).trim());
          modo = "CONSULTA";
        } else {
          modo = null;
        }
      } else if (l.startsWith("ESCLARECIMENTO|")) {
        if (esclarecimentoBloco == null) {
          esclarecimentoBloco = new StringBuilder(l);
          modo = "ESCLARECIMENTO";
        } else {
          modo = null;
        }
      } else if (FerramentaChamadaParser.parse(l) == null) {
        if ("CONSULTA".equals(modo) && consultaCorpo != null) {
          if (consultaCorpo.length() > 0) consultaCorpo.append('\n');
          consultaCorpo.append(l);
        } else if ("ESCLARECIMENTO".equals(modo) && esclarecimentoBloco != null) {
          esclarecimentoBloco.append('\n').append(l);
        } else {
          modo = null;
          if (!textoLivre.isEmpty()) textoLivre.append('\n');
          textoLivre.append(l);
        }
      } else {
        modo = null;
      }
    }

    if (!propostas.isEmpty()) {
      return new Interpretacao(RespostasIa.montarRespostaLancamento(propostas), true);
    }
    if (consultaCorpo != null) {
      // Mesmo comportamento do legado (consulta mesmo com corpo vazio); vazia não é reconhecida.
      return new Interpretacao(
          new AiResponse(
              "consulta", consultaCorpo.toString().trim(), List.of(), null, List.of(), List.of()),
          !consultaCorpo.toString().isBlank());
    }
    if (esclarecimentoBloco != null) {
      return new Interpretacao(interpretarEsclarecimento(esclarecimentoBloco.toString()), true);
    }

    String livre = textoLivre.toString().trim();

    return new Interpretacao(
        new AiResponse(
            "esclarecimento",
            livre.isEmpty() ? "Não consegui entender a resposta. Pode repetir?" : livre,
            List.of(),
            null,
            List.of(),
            List.of()),
        false);
  }

  /** Tira cercas de markdown, rótulos ("assistant:"), marcadores de lista e ênfase da linha. */
  public static String sanitizarLinha(String linha) {
    if (linha == null) return "";
    String l = linha.trim();
    l = l.replaceFirst("^```[a-zA-Z0-9_-]*\\s*", "");
    if (l.equals("```")) return "";
    l = l.replaceFirst("^(?i)(assistant|resposta|output)\\s*:\\s*", "");
    l = l.replaceFirst("^[-*]\\s+", "");
    l = l.replace("**", "").replace("__", "").trim();
    if ((l.startsWith("`") && l.endsWith("`")) || (l.startsWith("\"") && l.endsWith("\""))) {
      l = l.substring(1, l.length() - 1).trim();
    }
    l = l.replace("**", "").replace("__", "").trim();
    return l;
  }

  private static AiResponse.AiPropostaLancamento parseLancamento(String linha) {
    String[] partes = linha.split("\\|", -1);
    if (partes.length < 4) {
      return null;
    }

    String tipo = partes[1].trim().toUpperCase();
    if (!tipo.equals("ENTRADA") && !tipo.equals("SAIDA")) {
      return null;
    }

    BigDecimal valor = RespostasIa.parseValor(partes[2]);
    if (valor == null || valor.signum() <= 0) {
      return null;
    }

    String data = partes[3].trim();
    if (!data.matches("\\d{4}-\\d{2}-\\d{2}")) {
      data = LocalDate.now(FUSO).toString();
    }

    // categoriaId sempre nulo: a IA não tem acesso aos IDs reais do banco (evita id inventado).
    String categoriaSugerida = partes.length > 5 ? partes[5].trim() : "";
    if (categoriaSugerida.isBlank()) {
      categoriaSugerida = null;
    }
    String descricao = partes.length > 6 ? partes[6].trim() : "";
    if (descricao.isBlank()) {
      descricao = null;
    }

    return new AiResponse.AiPropostaLancamento(
        tipo, valor, data, null, categoriaSugerida, descricao);
  }

  private static AiResponse interpretarEsclarecimento(String t) {
    String[] linhas = t.split("\\R", 2);
    String primeira = linhas[0];
    String continuacao = linhas.length > 1 ? linhas[1].trim() : "";
    String[] partes = primeira.split("\\|", -1);
    String corpo = partes.length > 1 ? partes[1].trim() : "Não entendi. Pode explicar melhor?";
    if (!continuacao.isBlank()) {
      corpo = (corpo + "\n" + continuacao).trim();
    }
    List<String> opcoes = new ArrayList<>();
    for (int i = 2; i < partes.length; i++) {
      String opcao = partes[i].trim();
      if (!opcao.isBlank()) {
        opcoes.add(opcao);
      }
    }
    if (opcoes.isEmpty()) {
      opcoes.add("Tentar novamente");
    }
    return new AiResponse("esclarecimento", corpo, List.of(), null, List.of(), opcoes);
  }
}
