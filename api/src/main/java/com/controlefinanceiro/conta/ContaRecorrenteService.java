package com.controlefinanceiro.conta;

import com.controlefinanceiro.categoria.Categoria;
import com.controlefinanceiro.categoria.CategoriaRepository;
import com.controlefinanceiro.common.CategoriaNaoEncontradaException;
import com.controlefinanceiro.common.CategoriaTipoIncompativelException;
import com.controlefinanceiro.common.ContaAPagarNaoEncontradoException;
import com.controlefinanceiro.common.Relogio;
import com.controlefinanceiro.empresa.EmpresaRepository;
import com.controlefinanceiro.usuario.UsuarioRepository;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cadastro das contas fixas (recorrentes), escopado por empresa e usuário do token. Ao criar,
 * editar ou reativar, já gera a conta da competência que estiver na janela (sem esperar o job).
 */
@Service
public class ContaRecorrenteService {

  private final ContaRecorrenteRepository repository;
  private final ContaRecorrenteGerador gerador;
  private final CategoriaRepository categoriaRepository;
  private final EmpresaRepository empresaRepository;
  private final UsuarioRepository usuarioRepository;
  private final Relogio relogio;

  public ContaRecorrenteService(
      ContaRecorrenteRepository repository,
      ContaRecorrenteGerador gerador,
      CategoriaRepository categoriaRepository,
      EmpresaRepository empresaRepository,
      UsuarioRepository usuarioRepository,
      Relogio relogio) {
    this.repository = repository;
    this.gerador = gerador;
    this.categoriaRepository = categoriaRepository;
    this.empresaRepository = empresaRepository;
    this.usuarioRepository = usuarioRepository;
    this.relogio = relogio;
  }

  @Transactional(readOnly = true)
  public List<ContaRecorrenteResponse> listar(Long empresaId, Long usuarioId) {
    return repository.listar(empresaId, usuarioId).stream()
        .map(ContaRecorrenteResponse::new)
        .toList();
  }

  @Transactional
  public ContaRecorrenteResponse criar(
      Long empresaId, Long usuarioId, ContaRecorrenteRequest request) {
    LocalDate hoje = relogio.hoje();
    ContaRecorrente r = new ContaRecorrente();
    r.setEmpresa(empresaRepository.getReferenceById(empresaId));
    r.setUsuario(usuarioRepository.getReferenceById(usuarioId));
    aplicar(r, empresaId, request);
    r.setAtivo(request.ativo() == null || request.ativo());
    r.setProximaGeracao(CalendarioRecorrente.primeiraCompetencia(r.getDiaVencimento(), hoje));
    r = repository.saveAndFlush(r);
    if (r.isAtivo()) {
      gerador.gerar(r, hoje);
    }
    return new ContaRecorrenteResponse(r);
  }

  @Transactional
  public ContaRecorrenteResponse editar(
      Long id, Long empresaId, Long usuarioId, ContaRecorrenteRequest request) {
    LocalDate hoje = relogio.hoje();
    ContaRecorrente r = buscar(id, empresaId, usuarioId);
    boolean estavaAtiva = r.isAtivo();
    int diaAnterior = r.getDiaVencimento();
    aplicar(r, empresaId, request);
    if (request.ativo() != null) {
      r.setAtivo(request.ativo());
    }
    if ((!estavaAtiva && r.isAtivo()) || diaAnterior != r.getDiaVencimento()) {
      // Reativada: não cobra os meses em que ficou desligada. Dia mudado: a competência ainda não
      // gerada segue a mesma regra da criação (não nasce uma conta já vencida).
      LocalDate primeira = CalendarioRecorrente.primeiraCompetencia(r.getDiaVencimento(), hoje);
      if (r.getProximaGeracao().isBefore(primeira)) {
        r.setProximaGeracao(primeira);
      }
    }
    if (r.isAtivo()) {
      gerador.gerar(r, hoje);
    }
    return new ContaRecorrenteResponse(repository.saveAndFlush(r));
  }

  /** Exclui a conta fixa; as contas já geradas ficam (só perdem o vínculo). */
  @Transactional
  public void excluir(Long id, Long empresaId, Long usuarioId) {
    repository.delete(buscar(id, empresaId, usuarioId));
  }

  private ContaRecorrente buscar(Long id, Long empresaId, Long usuarioId) {
    return repository
        .travar(id, empresaId, usuarioId)
        .orElseThrow(
            () ->
                new ContaAPagarNaoEncontradoException(
                    "Conta fixa não encontrada: id=%d".formatted(id)));
  }

  private void aplicar(ContaRecorrente r, Long empresaId, ContaRecorrenteRequest request) {
    Categoria categoria =
        categoriaRepository
            .findByIdAndEmpresaId(request.categoriaId(), empresaId)
            .orElseThrow(
                () ->
                    new CategoriaNaoEncontradaException(
                        "Categoria não encontrada: id=%d".formatted(request.categoriaId())));
    if (!"SAIDA".equals(categoria.getTipo())) {
      throw new CategoriaTipoIncompativelException(
          "A categoria de uma conta fixa deve ser de SAÍDA.");
    }
    r.setCategoria(categoria);
    r.setDescricao(request.descricao().trim());
    r.setValor(request.valor().setScale(2, RoundingMode.UNNECESSARY));
    r.setDiaVencimento(request.diaVencimento());
  }
}
