package com.controlefinanceiro.conta;

import com.controlefinanceiro.categoria.Categoria;
import com.controlefinanceiro.categoria.CategoriaRepository;
import com.controlefinanceiro.common.CategoriaNaoEncontradaException;
import com.controlefinanceiro.common.CategoriaTipoIncompativelException;
import com.controlefinanceiro.common.ContaAPagarNaoEncontradoException;
import com.controlefinanceiro.common.OperacaoConflitanteException;
import com.controlefinanceiro.common.Relogio;
import com.controlefinanceiro.empresa.EmpresaRepository;
import com.controlefinanceiro.usuario.UsuarioRepository;
import java.math.RoundingMode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cadastro manual de contas a pagar (origem MANUAL): criar, editar e excluir. Editar e excluir só
 * valem para conta pendente: a paga tem lançamento gerado, e o caminho é desfazer a baixa antes.
 * Tudo escopado por empresa e usuário do token (outro usuário → 404).
 */
@Service
public class ContaAPagarCadastroService {

  static final String ORIGEM_MANUAL = "MANUAL";

  private final ContaAPagarRepository repository;
  private final CategoriaRepository categoriaRepository;
  private final EmpresaRepository empresaRepository;
  private final UsuarioRepository usuarioRepository;
  private final Relogio relogio;

  public ContaAPagarCadastroService(
      ContaAPagarRepository repository,
      CategoriaRepository categoriaRepository,
      EmpresaRepository empresaRepository,
      UsuarioRepository usuarioRepository,
      Relogio relogio) {
    this.repository = repository;
    this.categoriaRepository = categoriaRepository;
    this.empresaRepository = empresaRepository;
    this.usuarioRepository = usuarioRepository;
    this.relogio = relogio;
  }

  @Transactional
  public ContaAPagarResponse criar(Long empresaId, Long usuarioId, ContaAPagarRequest request) {
    ContaAPagar conta = new ContaAPagar();
    conta.setEmpresa(empresaRepository.getReferenceById(empresaId));
    conta.setUsuario(usuarioRepository.getReferenceById(usuarioId));
    conta.setOrigem(ORIGEM_MANUAL);
    conta.setData(relogio.hoje());
    conta.setPago(false);
    aplicar(conta, empresaId, request);
    return new ContaAPagarResponse(repository.save(conta), relogio.hoje());
  }

  @Transactional
  public ContaAPagarResponse editar(
      Long id, Long empresaId, Long usuarioId, ContaAPagarRequest request) {
    ContaAPagar conta = pendente(id, empresaId, usuarioId, "editar");
    aplicar(conta, empresaId, request);
    return new ContaAPagarResponse(repository.saveAndFlush(conta), relogio.hoje());
  }

  @Transactional
  public void excluir(Long id, Long empresaId, Long usuarioId) {
    repository.delete(pendente(id, empresaId, usuarioId, "excluir"));
  }

  private ContaAPagar pendente(Long id, Long empresaId, Long usuarioId, String acao) {
    ContaAPagar conta =
        repository
            .findByIdAndEmpresaIdAndUsuarioId(id, empresaId, usuarioId)
            .orElseThrow(
                () ->
                    new ContaAPagarNaoEncontradoException(
                        "Conta a pagar não encontrada: id=%d".formatted(id)));
    if (conta.isPago()) {
      throw new OperacaoConflitanteException(
          "Esta conta já está paga. Para %s, desfaça a baixa antes.".formatted(acao));
    }
    if (!ORIGEM_MANUAL.equals(conta.getOrigem())
        && !ContaRecorrenteGerador.ORIGEM_RECORRENTE.equals(conta.getOrigem())) {
      // Item importado (fatura/extrato): mexer nele descasaria do documento de origem.
      throw new OperacaoConflitanteException(
          "Esta conta veio de uma importação e não pode ser alterada aqui.");
    }
    return conta;
  }

  private void aplicar(ContaAPagar conta, Long empresaId, ContaAPagarRequest request) {
    Categoria categoria =
        categoriaRepository
            .findByIdAndEmpresaId(request.categoriaId(), empresaId)
            .orElseThrow(
                () ->
                    new CategoriaNaoEncontradaException(
                        "Categoria não encontrada: id=%d".formatted(request.categoriaId())));
    if (!"SAIDA".equals(categoria.getTipo())) {
      throw new CategoriaTipoIncompativelException(
          "A categoria de uma conta a pagar deve ser de SAÍDA.");
    }
    conta.setCategoria(categoria);
    conta.setDescricao(request.descricao().trim());
    conta.setValor(request.valor().setScale(2, RoundingMode.UNNECESSARY));
    conta.setVencimento(request.vencimento());
    conta.setParcelaAtual(request.parcelaAtual());
    conta.setParcelaTotal(request.parcelaTotal());
  }
}
