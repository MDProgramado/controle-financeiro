package com.controlefinanceiro.ai.tools;

import com.controlefinanceiro.common.Relogio;
import com.controlefinanceiro.conta.ContaAPagarResponse;
import com.controlefinanceiro.conta.ContaAPagarService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Ferramenta {@code listar_contas_a_pagar}: totais das contas do usuário e as próximas a vencer.
 *
 * <ul>
 *   <li>O tenant vem do {@link ContextoFerramenta} (JWT, via ToolContext), nunca dos argumentos.
 *   <li>Datas de negócio em America/Sao_Paulo ({@link Relogio}).
 *   <li>Minimização: no máximo {@value #MAXIMO_CONTAS} contas, só descrição (cortada), valor,
 *       vencimento, status e categoria. A quantidade total vai junto para o modelo saber que a
 *       lista foi cortada.
 * </ul>
 */
@Component
public class FerramentaContasAPagar {

  static final int MAXIMO_CONTAS = 10;
  static final int DIAS_A_VENCER = 7;
  private static final int MAXIMO_DESCRICAO = 80;
  private static final Set<String> STATUS = Set.of("PENDENTE", "VENCIDO", "PAGO", "EM_ABERTO");
  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_EVEN);

  private final ContaAPagarService contaService;
  private final Relogio relogio;

  public FerramentaContasAPagar(ContaAPagarService contaService, Relogio relogio) {
    this.contaService = contaService;
    this.relogio = relogio;
  }

  /**
   * @param args {@code status} (PENDENTE, VENCIDO, PAGO ou EM_ABERTO; padrão EM_ABERTO, que é
   *     pendente + vencido), {@code vencimentoDe} e {@code vencimentoAte} (yyyy-MM-dd, opcionais)
   */
  public ResultadoFerramenta listar(JsonNode args, ContextoFerramenta contexto) {
    String status = texto(args, "status");
    status = status == null ? "EM_ABERTO" : status.toUpperCase(Locale.ROOT);
    if (!STATUS.contains(status)) {
      return erro("status deve ser PENDENTE, VENCIDO, PAGO ou EM_ABERTO");
    }
    LocalDate de;
    LocalDate ate;
    try {
      de = data(args, "vencimentoDe");
      ate = data(args, "vencimentoAte");
    } catch (DateTimeParseException e) {
      return erro("datas no formato yyyy-MM-dd");
    }
    if (de != null && ate != null && de.isAfter(ate)) {
      return erro("vencimentoDe depois de vencimentoAte");
    }

    LocalDate hoje = relogio.hoje();
    Boolean pago = "PAGO".equals(status) ? Boolean.TRUE : Boolean.FALSE;
    String filtro = status;
    List<ContaAPagarResponse> contas =
        contaService.listar(contexto.empresaId(), contexto.usuarioId(), pago, de, ate).stream()
            .filter(c -> "EM_ABERTO".equals(filtro) || filtro.equals(c.status()))
            .toList();

    BigDecimal total = ZERO;
    BigDecimal vencido = ZERO;
    BigDecimal aVencer = ZERO;
    LocalDate limite = hoje.plusDays(DIAS_A_VENCER);
    for (ContaAPagarResponse c : contas) {
      BigDecimal valor = c.valor() == null ? ZERO : c.valor();
      total = total.add(valor);
      if ("VENCIDO".equals(c.status())) {
        vencido = vencido.add(valor);
      } else if ("PENDENTE".equals(c.status())
          && c.dataVencimento() != null
          && !c.dataVencimento().isAfter(limite)) {
        aVencer = aVencer.add(valor);
      }
    }

    ObjectNode json = MAPPER.createObjectNode();
    json.put("hoje", hoje.toString());
    json.put("status", status);
    json.put("quantidade", contas.size());
    json.put("total", moeda(total));
    if (!"PAGO".equals(status)) {
      json.put("total_vencido", moeda(vencido));
      json.put("total_a_vencer_7_dias", moeda(aVencer));
    }
    ArrayNode lista = json.putArray("contas");
    // Próximas a vencer primeiro (por vencimento), depois as vencidas: com muitas vencidas, a
    // pergunta "qual a próxima conta?" ainda acha a resposta dentro do corte de 10.
    contas.stream()
        .sorted(Comparator.comparing((ContaAPagarResponse c) -> "VENCIDO".equals(c.status())))
        .limit(MAXIMO_CONTAS)
        .forEach(c -> item(lista.addObject(), c));
    json.put("lista_cortada", contas.size() > MAXIMO_CONTAS);
    return new ResultadoFerramenta(json.toString());
  }

  private static void item(ObjectNode item, ContaAPagarResponse c) {
    item.put("descricao", cortar(c.descricao()));
    item.put("valor", moeda(c.valor() == null ? ZERO : c.valor()));
    item.put("vencimento", c.dataVencimento() == null ? null : c.dataVencimento().toString());
    item.put("status", c.status());
    if (c.categoriaNome() != null) {
      item.put("categoria", c.categoriaNome());
    }
    if (c.parcelaTotal() != null && c.parcelaAtual() != null) {
      item.put("parcela", c.parcelaAtual() + "/" + c.parcelaTotal());
    }
  }

  private static String cortar(String texto) {
    if (texto == null) {
      return "";
    }
    String limpo = texto.replaceAll("\\s+", " ").trim();
    return limpo.codePointCount(0, limpo.length()) <= MAXIMO_DESCRICAO
        ? limpo
        : limpo.substring(0, limpo.offsetByCodePoints(0, MAXIMO_DESCRICAO));
  }

  private static String moeda(BigDecimal valor) {
    return valor.setScale(2, RoundingMode.HALF_EVEN).toPlainString();
  }

  private static String texto(JsonNode args, String campo) {
    if (args == null || !args.hasNonNull(campo)) {
      return null;
    }
    String valor = args.get(campo).asString().trim();
    return valor.isEmpty() ? null : valor;
  }

  private static LocalDate data(JsonNode args, String campo) {
    String valor = texto(args, campo);
    return valor == null ? null : LocalDate.parse(valor);
  }

  private static ResultadoFerramenta erro(String mensagem) {
    ObjectNode json = MAPPER.createObjectNode();
    json.put("erro", mensagem);
    return new ResultadoFerramenta(json.toString());
  }
}
