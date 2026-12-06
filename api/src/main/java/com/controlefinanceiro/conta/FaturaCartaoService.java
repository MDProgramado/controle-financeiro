package com.controlefinanceiro.conta;

import com.controlefinanceiro.categoria.Categoria;
import com.controlefinanceiro.common.OperacaoConflitanteException;
import com.controlefinanceiro.common.Relogio;
import com.controlefinanceiro.lancamento.LancamentoRequest;
import com.controlefinanceiro.lancamento.LancamentoService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Fatura de cartão inteira: listar, pagar e desfazer.
 *
 * <p>Pagar gera UM lançamento de SAÍDA por categoria (a soma dos itens da categoria), para o
 * dashboard continuar certo por categoria, e liga cada conta ao lançamento da sua. Tudo numa
 * transação, com as contas travadas (SELECT ... FOR UPDATE, na ordem do id). Desfazer exclui esses
 * lançamentos e devolve todas as contas pagas da fatura a pendentes.
 */
@Service
public class FaturaCartaoService {

  private static final int DESCRICAO_MAXIMA = 200;
  private static final DateTimeFormatter MES_ANO = DateTimeFormatter.ofPattern("MM/yyyy");

  private final FaturaCartaoRepository faturaRepository;
  private final ContaAPagarRepository contaRepository;
  private final LancamentoService lancamentoService;
  private final Relogio relogio;

  public FaturaCartaoService(
      FaturaCartaoRepository faturaRepository,
      ContaAPagarRepository contaRepository,
      LancamentoService lancamentoService,
      Relogio relogio) {
    this.faturaRepository = faturaRepository;
    this.contaRepository = contaRepository;
    this.lancamentoService = lancamentoService;
    this.relogio = relogio;
  }

  @Transactional(readOnly = true)
  public List<FaturaCartaoResponse> listar(Long empresaId, Long usuarioId) {
    Map<Long, Object[]> resumo = new HashMap<>();
    for (Object[] linha : contaRepository.resumoPorFatura(empresaId, usuarioId)) {
      resumo.put((Long) linha[0], linha);
    }
    List<FaturaCartaoResponse> faturas = new ArrayList<>();
    for (FaturaCartao f : faturaRepository.findByEmpresaIdAndUsuarioId(empresaId, usuarioId)) {
      Object[] r = resumo.get(f.getId());
      faturas.add(
          new FaturaCartaoResponse(
              f.getId(),
              f.getMesReferencia(),
              f.getDataVencimento(),
              r == null ? BigDecimal.ZERO.setScale(2) : (BigDecimal) r[3],
              r == null ? 0 : ((Number) r[1]).intValue(),
              r == null ? 0 : ((Number) r[2]).intValue()));
    }
    return faturas;
  }

  @Transactional
  public FaturaCartaoResponse pagar(Long faturaId, Long empresaId, Long usuarioId) {
    FaturaCartao fatura = fatura(faturaId, empresaId, usuarioId);
    List<ContaAPagar> pendentes =
        contaRepository.travarDaFatura(faturaId, empresaId, usuarioId, false);
    if (pendentes.isEmpty()) {
      throw new OperacaoConflitanteException("Esta fatura não tem contas pendentes para pagar.");
    }

    // Agrupa por categoria, na ordem em que aparecem.
    Map<Long, List<ContaAPagar>> porCategoria = new LinkedHashMap<>();
    for (ContaAPagar c : pendentes) {
      porCategoria.computeIfAbsent(c.getCategoria().getId(), k -> new ArrayList<>()).add(c);
    }
    LocalDate hoje = relogio.hoje();
    String mesAno = mesAno(fatura);
    for (List<ContaAPagar> contas : porCategoria.values()) {
      Categoria categoria = contas.get(0).getCategoria();
      BigDecimal soma =
          contas.stream().map(ContaAPagar::getValor).reduce(BigDecimal.ZERO, BigDecimal::add);
      Long lancamentoId =
          lancamentoService
              .criarPagamento(
                  empresaId,
                  usuarioId,
                  new LancamentoRequest(
                      categoria.getId(),
                      "SAIDA",
                      soma,
                      hoje,
                      limitar("Fatura " + mesAno + " — " + categoria.getNome())))
              .id();
      for (ContaAPagar c : contas) {
        c.setPago(true);
        c.setPagoEm(relogio.agora());
        c.setLancamentoId(lancamentoId);
        c.setPagoViaFatura(true);
      }
    }
    contaRepository.saveAllAndFlush(pendentes);
    return resumo(fatura, empresaId, usuarioId);
  }

  @Transactional
  public FaturaCartaoResponse estornar(Long faturaId, Long empresaId, Long usuarioId) {
    FaturaCartao fatura = fatura(faturaId, empresaId, usuarioId);
    // Só as pagas PELA FATURA: a baixa feita antes, conta a conta, fica como está.
    List<ContaAPagar> pagas =
        contaRepository.travarDaFatura(faturaId, empresaId, usuarioId, true).stream()
            .filter(ContaAPagar::isPagoViaFatura)
            .toList();
    if (pagas.isEmpty()) {
      throw new OperacaoConflitanteException("Esta fatura não tem contas pagas para desfazer.");
    }
    Set<Long> lancamentos = new LinkedHashSet<>();
    for (ContaAPagar c : pagas) {
      if (c.getLancamentoId() != null) {
        lancamentos.add(c.getLancamentoId());
      }
      c.setPago(false);
      c.setPagoEm(null);
      c.setLancamentoId(null);
      c.setPagoViaFatura(false);
    }
    // Desvincula ANTES de excluir: as contas referenciam os lançamentos (FK).
    contaRepository.saveAllAndFlush(pagas);
    for (Long lancamentoId : lancamentos) {
      // Segurança: só exclui o lançamento que nenhuma outra conta ainda referencia.
      if (contaRepository.contarPorLancamento(lancamentoId, empresaId, usuarioId) == 0) {
        lancamentoService.excluir(lancamentoId, empresaId, usuarioId);
      }
    }
    return resumo(fatura, empresaId, usuarioId);
  }

  private FaturaCartao fatura(Long faturaId, Long empresaId, Long usuarioId) {
    return faturaRepository
        .findByIdAndEmpresaIdAndUsuarioId(faturaId, empresaId, usuarioId)
        .orElseThrow(
            () ->
                new FaturaCartaoNaoEncontradaException(
                    "Fatura não encontrada: id=%d".formatted(faturaId)));
  }

  private FaturaCartaoResponse resumo(FaturaCartao fatura, Long empresaId, Long usuarioId) {
    return listar(empresaId, usuarioId).stream()
        .filter(f -> f.id().equals(fatura.getId()))
        .findFirst()
        .orElseThrow();
  }

  private static String mesAno(FaturaCartao fatura) {
    LocalDate referencia =
        fatura.getMesReferencia() != null ? fatura.getMesReferencia() : fatura.getDataVencimento();
    return referencia.format(MES_ANO);
  }

  private static String limitar(String descricao) {
    return descricao.length() <= DESCRICAO_MAXIMA
        ? descricao
        : descricao.substring(0, DESCRICAO_MAXIMA);
  }
}
