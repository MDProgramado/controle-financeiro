package com.controlefinanceiro.ai.springai;

import com.controlefinanceiro.ai.AiResponse;
import com.controlefinanceiro.ai.SanitizadorPrompt;
import com.controlefinanceiro.ai.tools.ContextoFerramenta;
import com.controlefinanceiro.ai.tools.FerramentaContasAPagar;
import com.controlefinanceiro.ai.tools.FerramentasFinanceiras;
import com.controlefinanceiro.ai.tools.ResultadoFerramenta;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.model.tool.ToolCallLimitExceededException;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Ferramentas nativas (@Tool) do motor Spring AI. Mesmos cálculos determinísticos do motor legado
 * ({@link FerramentasFinanceiras}); muda só a forma de chamar.
 *
 * <ul>
 *   <li>{@code empresaId} e {@code usuarioId} vêm EXCLUSIVAMENTE do {@link ToolContext} (montado
 *       pelo backend a partir do JWT). Não existem como parâmetro: o schema enviado ao modelo não
 *       os tem e um argumento extra com esse nome é ignorado.
 *   <li>O resultado volta ao modelo sanitizado e entre {@code <resultado_ferramenta>}, no mesmo
 *       formato do legado.
 *   <li>Citações e uso de IA da ferramenta (RAG) vão para o {@link ColetorFerramentas} do contexto.
 *   <li>Exceções viram mensagem genérica no {@link ProcessadorExcecaoFerramentas}; o limite de
 *       chamadas por turno é configurado em {@code spring.ai.tools.limits.*}.
 * </ul>
 */
@Component
public class FerramentasIa {

  public static final String CHAVE_EMPRESA = "empresaId";
  public static final String CHAVE_USUARIO = "usuarioId";
  public static final String CHAVE_COLETOR = "coletor";

  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private final FerramentasFinanceiras financeiras;
  private final FerramentaContasAPagar contasAPagar;

  /** Sem a ferramenta de contas a pagar (testes das demais ferramentas). */
  public FerramentasIa(FerramentasFinanceiras financeiras) {
    this(financeiras, null);
  }

  @Autowired
  public FerramentasIa(FerramentasFinanceiras financeiras, FerramentaContasAPagar contasAPagar) {
    this.financeiras = financeiras;
    this.contasAPagar = contasAPagar;
  }

  /** ToolContext de uma mensagem: tenant do JWT e o coletor de citações/uso. */
  public static Map<String, Object> contexto(
      Long empresaId, Long usuarioId, ColetorFerramentas coletor) {
    Map<String, Object> mapa = new HashMap<>();
    mapa.put(CHAVE_EMPRESA, empresaId);
    mapa.put(CHAVE_USUARIO, usuarioId);
    mapa.put(CHAVE_COLETOR, coletor);
    return mapa;
  }

  /**
   * {@code true} quando o turno parou no limite de chamadas de ferramenta ({@code
   * spring.ai.tools.limits.*}). O ToolCallingAdvisor não propaga a exceção: devolve uma geração com
   * esse finishReason e um texto técnico em inglês, que nunca vai para o usuário (use {@link
   * #respostaLimiteAtingido()}).
   */
  public static boolean limiteAtingido(ChatResponse resposta) {
    if (resposta == null) {
      return false;
    }
    return resposta.getResults().stream()
        .map(g -> g.getMetadata() == null ? null : g.getMetadata().getFinishReason())
        .anyMatch(ToolCallLimitExceededException.FINISH_REASON::equalsIgnoreCase);
  }

  /** Resposta ao usuário quando o limite de chamadas de ferramenta do turno é atingido. */
  public static AiResponse respostaLimiteAtingido() {
    return new AiResponse(
        "esclarecimento",
        "Não consegui concluir a consulta com segurança. Pode reformular a pergunta?",
        List.of(),
        null,
        List.of(),
        List.of("Tentar novamente", "Falar com atendente"));
  }

  @Tool(
      resultConverter = ResultadoTextoConverter.class,
      name = "listar_categorias",
      description = "Lista as categorias de lançamento da empresa (id, nome e tipo ENTRADA/SAIDA).")
  public String listarCategorias(ToolContext contexto) {
    return executar(args(), contexto, financeiras::listarCategorias);
  }

  @Tool(
      resultConverter = ResultadoTextoConverter.class,
      name = "consultar_historico_e_comparativo",
      description =
          "Totais de entradas, saídas e saldo por mês, do mês atual para trás, para comparar meses"
              + " (ex.: este mês contra o anterior).")
  public String consultarHistoricoEComparativo(
      @ToolParam(
              description = "Quantos meses considerar, de 1 a 36, contando o atual (padrão 1).",
              required = false)
          Integer meses,
      ToolContext contexto) {
    ObjectNode args = args();
    if (meses != null) {
      args.put("meses", meses);
    }
    return executar(args, contexto, financeiras::consultarHistoricoEComparativo);
  }

  @Tool(
      resultConverter = ResultadoTextoConverter.class,
      name = "diagnosticar_orcamento_50_30_20",
      description =
          "Diagnóstico da regra 50/30/20 (necessidades, desejos e futuro) de um mês, em valores e"
              + " em percentual da renda.")
  public String diagnosticarOrcamento503020(
      @ToolParam(description = "Mês de 1 a 12 (padrão: mês atual).", required = false) Integer mes,
      @ToolParam(description = "Ano com 4 dígitos (padrão: ano atual).", required = false)
          Integer ano,
      ToolContext contexto) {
    ObjectNode args = args();
    if (mes != null) {
      args.put("mes", mes);
    }
    if (ano != null) {
      args.put("ano", ano);
    }
    return executar(args, contexto, financeiras::diagnosticarOrcamento503020);
  }

  @Tool(
      resultConverter = ResultadoTextoConverter.class,
      name = "detectar_ralos_e_recorrencias",
      description = "Detecta gastos recorrentes e pequenos gastos frequentes (ralos) do usuário.")
  public String detectarRalosERecorrencias(ToolContext contexto) {
    return executar(args(), contexto, financeiras::detectarRalosERecorrencias);
  }

  @Tool(
      resultConverter = ResultadoTextoConverter.class,
      name = "simular_quitacao_ou_juros",
      description =
          "Simula um financiamento ou parcelamento com juros compostos: parcela, total pago e"
              + " juros totais.")
  public String simularQuitacaoOuJuros(
      @ToolParam(description = "Valor principal em reais, ex.: 1000.00.") BigDecimal valor,
      @ToolParam(description = "Taxa de juros MENSAL em percentual, ex.: 2.5 para 2,5% ao mês.")
          BigDecimal taxaMensalPercentual,
      @ToolParam(description = "Número de parcelas, de 1 a 360 (padrão 12).", required = false)
          Integer parcelas,
      ToolContext contexto) {
    ObjectNode args = args();
    if (valor != null) {
      args.put("valor", valor);
    }
    if (taxaMensalPercentual != null) {
      args.put("taxa_mensal", taxaMensalPercentual);
    }
    if (parcelas != null) {
      args.put("parcelas", parcelas);
    }
    return executar(args, contexto, financeiras::simularQuitacaoOuJuros);
  }

  @Tool(
      resultConverter = ResultadoTextoConverter.class,
      name = "consultar_base_conhecimento",
      description =
          "Busca na base pública de educação financeira (BCB, CVM, CDC, leis). Use para perguntas"
              + " sobre regras, direitos e conceitos; cite a fonte quando houver.")
  public String consultarBaseConhecimento(
      @ToolParam(description = "Termos de busca, em português.") String query,
      @ToolParam(description = "Quantos trechos buscar, de 1 a 10 (padrão 5).", required = false)
          Integer topK,
      ToolContext contexto) {
    ObjectNode args = args();
    args.put("query", query == null ? "" : query);
    if (topK != null) {
      args.put("topK", topK);
    }
    return executar(args, contexto, financeiras::consultarBaseConhecimento);
  }

  @Tool(
      resultConverter = ResultadoTextoConverter.class,
      name = "listar_contas_a_pagar",
      description =
          "Contas a pagar do usuário: totais (vencido e a vencer nos próximos 7 dias) e até 10"
              + " contas, primeiro as próximas a vencer (por vencimento) e depois as vencidas. Use"
              + " para perguntas sobre contas, boletos e vencimentos.")
  public String listarContasAPagar(
      @ToolParam(
              description =
                  "PENDENTE (ainda não venceu), VENCIDO, PAGO ou EM_ABERTO (pendente + vencido)."
                      + " Padrão: EM_ABERTO.",
              required = false)
          String status,
      @ToolParam(description = "Vencimento a partir de (YYYY-MM-DD).", required = false)
          String vencimentoDe,
      @ToolParam(description = "Vencimento até (YYYY-MM-DD).", required = false)
          String vencimentoAte,
      ToolContext contexto) {
    if (contasAPagar == null) {
      throw new IllegalStateException("Ferramenta de contas a pagar indisponível");
    }
    ObjectNode args = args();
    if (status != null) {
      args.put("status", status);
    }
    if (vencimentoDe != null) {
      args.put("vencimentoDe", vencimentoDe);
    }
    if (vencimentoAte != null) {
      args.put("vencimentoAte", vencimentoAte);
    }
    return executar(args, contexto, contasAPagar::listar);
  }

  private static ObjectNode args() {
    return MAPPER.createObjectNode();
  }

  private String executar(
      JsonNode args,
      ToolContext contexto,
      BiFunction<JsonNode, ContextoFerramenta, ResultadoFerramenta> funcao) {
    ResultadoFerramenta resultado = funcao.apply(args, tenant(contexto));
    Object coletor = contexto == null ? null : contexto.getContext().get(CHAVE_COLETOR);
    if (coletor instanceof ColetorFerramentas c) {
      c.registrar(resultado.citacoes(), resultado.usos());
    }
    // Mesmo payload do motor legado (AiService.comResultadoDaFerramenta).
    String payload =
        MAPPER.writeValueAsString(
            Map.of(
                "resultado",
                resultado.conteudo(),
                "citacoes",
                resultado.citacoes() == null ? List.of() : resultado.citacoes()));
    return SanitizadorPrompt.envolver(SanitizadorPrompt.TAG_FERRAMENTA, payload);
  }

  /** Tenant só do ToolContext; sem ele a ferramenta não executa (vira mensagem genérica). */
  private static ContextoFerramenta tenant(ToolContext contexto) {
    Map<String, Object> mapa = contexto == null ? Map.of() : contexto.getContext();
    Long empresa = paraLong(mapa.get(CHAVE_EMPRESA));
    Long usuario = paraLong(mapa.get(CHAVE_USUARIO));
    if (empresa == null || usuario == null) {
      throw new IllegalStateException("ToolContext sem empresa/usuário");
    }
    return new ContextoFerramenta(empresa, usuario);
  }

  private static Long paraLong(Object valor) {
    if (valor instanceof Number n) {
      return n.longValue();
    }
    if (valor instanceof String s && !s.isBlank()) {
      try {
        return Long.valueOf(s.trim());
      } catch (NumberFormatException e) {
        return null;
      }
    }
    return null;
  }
}
