package com.controlefinanceiro.ai;

import com.controlefinanceiro.ai.springai.RespostaAssistente;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Converte o histórico do chat entre os formatos dos dois motores. A memória ({@link
 * AiMemoryStore}) guarda a resposta do assistente no formato de quem respondeu: pipes no legado,
 * JSON de {@link RespostaAssistente} no spring-ai. Uma sessão que atravessa a troca de motor (ou o
 * rollback) mandaria ao modelo exemplos no formato errado, e o modelo tende a imitar o histórico.
 *
 * <p>Cada resposta do assistente que estiver no formato do outro motor é convertida. Se a conversão
 * falhar, o par inteiro sai (a resposta e a pergunta do usuário que a antecede): melhor perder um
 * turno do que mandar um exemplo errado ou uma pergunta sem resposta.
 */
public final class HistoricoIa {

  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private HistoricoIa() {}

  /** Para o motor spring-ai: respostas no protocolo de pipes viram o JSON de RespostaAssistente. */
  public static List<AiMessage> paraJson(List<AiMessage> historico) {
    return converter(
        historico,
        conteudo ->
            (ProtocoloLegado.temLinhaDoProtocolo(conteudo)
                    ? ProtocoloLegado.reconhecer(conteudo)
                        .flatMap(HistoricoIa::paraRespostaAssistente)
                        .map(MAPPER::writeValueAsString)
                    : Optional.of(conteudo))
                .map(HistoricoIa::jsonSemCitacoes));
  }

  /**
   * Histórico gravado antes da troca ainda traz citações no texto, e o modelo imita o histórico. No
   * JSON, a limpeza é só no campo {@code texto} (o regex no JSON cru pegaria arrays).
   */
  private static String jsonSemCitacoes(String conteudo) {
    if (!pareceJson(conteudo)) {
      return GuardrailSaida.semCitacoes(conteudo);
    }
    return lerJson(conteudo)
        .filter(r -> !GuardrailSaida.semCitacoes(r.texto()).equals(r.texto()))
        .map(
            r ->
                MAPPER.writeValueAsString(
                    new RespostaAssistente(
                        r.intent(),
                        GuardrailSaida.semCitacoes(r.texto()),
                        r.propostas(),
                        r.opcoes(),
                        r.contas())))
        .orElse(conteudo);
  }

  /** Para o motor legado: respostas em JSON de RespostaAssistente viram linhas do protocolo. */
  public static List<AiMessage> paraProtocolo(List<AiMessage> historico) {
    return converter(
        historico,
        conteudo ->
            (pareceJson(conteudo)
                    ? lerJson(conteudo).flatMap(HistoricoIa::paraLinhas)
                    : Optional.of(conteudo))
                .map(GuardrailSaida::semCitacoes));
  }

  private static List<AiMessage> converter(
      List<AiMessage> historico, Function<String, Optional<String>> conversao) {
    if (historico == null || historico.isEmpty()) {
      return historico == null ? List.of() : historico;
    }
    List<AiMessage> saida = new ArrayList<>(historico.size());
    for (AiMessage m : historico) {
      if (!"assistant".equals(m.role())) {
        saida.add(m);
        continue;
      }
      Optional<String> convertido = conversao.apply(m.content() == null ? "" : m.content());
      if (convertido.isPresent()) {
        saida.add(new AiMessage(m.role(), convertido.get()));
      } else if (!saida.isEmpty() && "user".equals(saida.get(saida.size() - 1).role())) {
        // Descarta o par: a pergunta que esta resposta respondia sai junto.
        saida.remove(saida.size() - 1);
      }
    }
    return saida;
  }

  private static Optional<RespostaAssistente> paraRespostaAssistente(AiResponse r) {
    return switch (r.intent()) {
      case "lancamento" -> {
        List<RespostaAssistente.PropostaIa> propostas = new ArrayList<>();
        for (AiResponse.AiPropostaLancamento p : r.propostas()) {
          propostas.add(
              new RespostaAssistente.PropostaIa(
                  p.tipo(),
                  p.valor().toPlainString(),
                  p.data(),
                  p.categoriaSugerida(),
                  p.descricao()));
        }
        yield Optional.of(
            new RespostaAssistente(
                RespostaAssistente.Intent.LANCAMENTO, r.resposta(), propostas, List.of()));
      }
      case "consulta" ->
          Optional.of(
              new RespostaAssistente(
                  RespostaAssistente.Intent.CONSULTA, r.resposta(), List.of(), List.of()));
      case "esclarecimento" ->
          Optional.of(
              new RespostaAssistente(
                  RespostaAssistente.Intent.ESCLARECIMENTO,
                  r.resposta(),
                  List.of(),
                  r.opcoes() == null ? List.of() : r.opcoes()));
      default -> Optional.empty();
    };
  }

  private static boolean pareceJson(String conteudo) {
    String t = conteudo.trim();
    return t.startsWith("{") && t.endsWith("}");
  }

  private static Optional<RespostaAssistente> lerJson(String conteudo) {
    try {
      RespostaAssistente r = MAPPER.readValue(conteudo.trim(), RespostaAssistente.class);
      return r == null || r.intent() == null || r.texto() == null || r.texto().isBlank()
          ? Optional.empty()
          : Optional.of(r);
    } catch (JacksonException | IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  private static Optional<String> paraLinhas(RespostaAssistente r) {
    return switch (r.intent()) {
      case LANCAMENTO -> {
        if (r.propostas() == null || r.propostas().isEmpty()) {
          yield Optional.empty();
        }
        List<String> linhas = new ArrayList<>();
        for (RespostaAssistente.PropostaIa p : r.propostas()) {
          BigDecimal valor = RespostasIa.parseValor(p.valor());
          if (valor == null || p.tipo() == null || p.data() == null) {
            yield Optional.empty();
          }
          linhas.add(
              String.join(
                  "|",
                  "LANCAMENTO",
                  p.tipo(),
                  valor.toPlainString(),
                  p.data(),
                  "",
                  campo(p.categoriaSugerida()),
                  campo(p.descricao())));
        }
        yield Optional.of(String.join("\n", linhas));
      }
      case CONSULTA -> Optional.of("CONSULTA|" + r.texto().trim());
      // O legado não tem protocolo de conta a pagar: no histórico, vira o texto da resposta.
      case CONTA_A_PAGAR -> Optional.of("CONSULTA|" + r.texto().trim());
      case ESCLARECIMENTO -> {
        List<String> partes = new ArrayList<>();
        partes.add("ESCLARECIMENTO");
        partes.add(campo(r.texto()));
        if (r.opcoes() != null) {
          r.opcoes().stream()
              .map(HistoricoIa::campo)
              .filter(o -> !o.isBlank())
              .forEach(partes::add);
        }
        yield Optional.of(String.join("|", partes));
      }
    };
  }

  /** Campo de uma linha do protocolo: sem "|" (separador) nem quebra de linha. */
  private static String campo(String valor) {
    return valor == null ? "" : valor.replace('|', '/').replaceAll("\\R+", " ").trim();
  }
}
