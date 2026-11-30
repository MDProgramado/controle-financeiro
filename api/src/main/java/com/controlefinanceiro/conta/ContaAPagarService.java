package com.controlefinanceiro.conta;

import com.controlefinanceiro.common.ContaAPagarJaPagaException;
import com.controlefinanceiro.common.ContaAPagarNaoEncontradoException;
import com.controlefinanceiro.common.LancamentoNaoEncontradoException;
import com.controlefinanceiro.common.OperacaoConflitanteException;
import com.controlefinanceiro.common.Relogio;
import com.controlefinanceiro.lancamento.LancamentoRequest;
import com.controlefinanceiro.lancamento.LancamentoResponse;
import com.controlefinanceiro.lancamento.LancamentoService;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ContaAPagarService {

  private static final org.slf4j.Logger LOG =
      org.slf4j.LoggerFactory.getLogger(ContaAPagarService.class);

  private static final int DESCRICAO_MAXIMA = 200;
  private static final String PREFIXO_DESCRICAO = "Pagamento: ";

  private final ContaAPagarRepository repository;
  private final LancamentoService lancamentoService;
  private final Relogio relogio;

  public ContaAPagarService(
      ContaAPagarRepository repository, LancamentoService lancamentoService, Relogio relogio) {
    this.repository = repository;
    this.lancamentoService = lancamentoService;
    this.relogio = relogio;
  }

  @Transactional(readOnly = true)
  public List<ContaAPagarResponse> listar(
      Long empresaId,
      Long usuarioId,
      Boolean pago,
      LocalDate vencimentoDe,
      LocalDate vencimentoAte) {
    LocalDate hoje = relogio.hoje();
    return repository
        .findByEmpresaIdAndUsuarioIdAndFiltros(
            empresaId, usuarioId, pago, vencimentoDe, vencimentoAte)
        .stream()
        .map(c -> new ContaAPagarResponse(c, hoje))
        .toList();
  }

  /**
   * Dá baixa: cria o lançamento de SAÍDA e marca a conta como paga. Sem data informada, usa hoje em
   * America/Sao_Paulo (nunca a data do servidor nem a UTC do navegador).
   */
  @Transactional
  public ContaAPagarResponse pagar(
      Long id, Long empresaId, Long usuarioId, LocalDate dataPagamento) {
    ContaAPagar conta = buscar(id, empresaId, usuarioId);

    if (conta.isPago()) {
      throw new ContaAPagarJaPagaException("Conta a pagar já foi baixada: id=%d".formatted(id));
    }

    LocalDate data = dataPagamento == null ? relogio.hoje() : dataPagamento;
    LancamentoResponse lancamento =
        lancamentoService.criar(
            empresaId,
            usuarioId,
            new LancamentoRequest(
                conta.getCategoria().getId(),
                "SAIDA",
                conta.getValor(),
                data,
                descricaoPagamento(conta.getDescricao())));

    conta.setPago(true);
    conta.setPagoEm(relogio.agora());
    conta.setLancamentoId(lancamento.id());
    return new ContaAPagarResponse(conta, relogio.hoje());
  }

  /**
   * Desfaz a baixa numa transação: exclui o lançamento gerado pelo pagamento e a conta volta para
   * pendente. Conta que não está paga → 409.
   */
  @Transactional
  public ContaAPagarResponse estornar(Long id, Long empresaId, Long usuarioId) {
    ContaAPagar conta = buscar(id, empresaId, usuarioId);
    if (!conta.isPago()) {
      throw new OperacaoConflitanteException("Esta conta não está paga: não há baixa a desfazer.");
    }
    Long lancamentoId = conta.getLancamentoId();
    if (lancamentoId != null && repository.contarPorLancamento(lancamentoId) > 1) {
      // Paga junto com a fatura: o lançamento soma várias contas da categoria.
      throw new OperacaoConflitanteException(
          "Esta conta foi paga junto com a fatura. Use 'desfazer' na fatura.");
    }
    conta.setPago(false);
    conta.setPagoEm(null);
    conta.setLancamentoId(null);
    // Desvincula ANTES de excluir: a conta referencia o lançamento (FK) e a exclusão de um
    // lançamento vinculado é recusada.
    repository.saveAndFlush(conta);
    if (lancamentoId != null) {
      try {
        lancamentoService.excluir(lancamentoId, empresaId, usuarioId);
      } catch (LancamentoNaoEncontradoException e) {
        // Já não existe: a baixa se desfaz do mesmo jeito (senão a conta ficaria presa como paga).
        LOG.warn("Estorno da conta {}: lançamento {} já não existia", id, lancamentoId);
      }
    }
    return new ContaAPagarResponse(conta, relogio.hoje());
  }

  private ContaAPagar buscar(Long id, Long empresaId, Long usuarioId) {
    return repository
        .findByIdAndEmpresaIdAndUsuarioId(id, empresaId, usuarioId)
        .orElseThrow(
            () ->
                new ContaAPagarNaoEncontradoException(
                    "Conta a pagar não encontrada: id=%d, empresa=%d".formatted(id, empresaId)));
  }

  private String descricaoPagamento(String descricao) {
    String valor = descricao == null ? "" : descricao;
    int limite = DESCRICAO_MAXIMA - PREFIXO_DESCRICAO.length();
    if (valor.length() > limite) {
      valor = valor.substring(0, limite);
    }
    return PREFIXO_DESCRICAO + valor;
  }
}
