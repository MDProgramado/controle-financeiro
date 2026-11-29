package com.controlefinanceiro.ai.springai;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;

/**
 * Formato da extração de PDF no motor Spring AI (JSON Schema enviado no system prompt). A validação
 * campo a campo continua a do {@code IaExtracaoService}: item inválido vai para "rejeitados" com o
 * motivo, sem derrubar o documento.
 */
public record ExtracaoIa(
    @JsonPropertyDescription("Lançamentos do documento") List<ItemIa> itens,
    @JsonPropertyDescription("Cabeçalho da fatura (só em fatura de cartão)") FaturaIa fatura) {

  public record ItemIa(
      @JsonPropertyDescription("YYYY-MM-DD") String data,
      @JsonPropertyDescription("Texto curto") String descricao,
      @JsonPropertyDescription("Número positivo com ponto decimal, ex.: 123.45") String valor,
      @JsonPropertyDescription("RECEITA, DESPESA_PAGA ou A_PAGAR") String tipo,
      @JsonPropertyDescription("Exatamente uma das categorias válidas do tenant") String categoria,
      @JsonPropertyDescription("CARTAO ou EXTRATO") String origem,
      @JsonPropertyDescription("Parcela atual (só A_PAGAR parcelado)") Integer parcelaAtual,
      @JsonPropertyDescription("Total de parcelas (só A_PAGAR parcelado)") Integer parcelaTotal) {}

  public record FaturaIa(
      @JsonPropertyDescription("Total da fatura, número") String total,
      @JsonPropertyDescription("YYYY-MM-DD") String vencimento,
      @JsonPropertyDescription("YYYY-MM-DD") String mesReferencia) {}
}
