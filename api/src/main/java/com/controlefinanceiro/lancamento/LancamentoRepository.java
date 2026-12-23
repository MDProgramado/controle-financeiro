package com.controlefinanceiro.lancamento;

import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repositório de lançamento. Toda consulta financeira é escalonada por empresa_id (tenant, R3) e
 * usuario_id (isolamento por usuário), usando os índices (empresa, usuario, data/categoria).
 */
public interface LancamentoRepository extends JpaRepository<Lancamento, Long> {

  @Query(
      "select l from Lancamento l where l.empresa.id = :empresaId and l.usuario.id = :usuarioId"
          + " and l.tipo = :tipo order by l.data desc")
  List<Lancamento> findByEmpresaIdAndUsuarioIdAndTipo(
      @Param("empresaId") Long empresaId,
      @Param("usuarioId") Long usuarioId,
      @Param("tipo") String tipo);

  /**
   * A categoria vem na mesma consulta (o {@link LancamentoResponse} a lê em toda linha) e o id
   * desempata lançamentos do mesmo dia: sem ele, a paginação podia repetir ou pular linhas.
   */
  @EntityGraph(attributePaths = "categoria")
  @Query(
      "select l from Lancamento l where l.empresa.id = :empresaId and l.usuario.id = :usuarioId"
          + " and (cast(:dataInicio as LocalDate) is null or l.data >= :dataInicio)"
          + " and (cast(:dataFim as LocalDate) is null or l.data < :dataFim)"
          + " and (:tipo is null or l.tipo = :tipo)"
          + " and (:categoriaId is null or l.categoria.id = :categoriaId)"
          + " order by l.data desc, l.id desc")
  Page<Lancamento> findByEmpresaIdAndUsuarioIdAndFiltros(
      @Param("empresaId") Long empresaId,
      @Param("usuarioId") Long usuarioId,
      @Param("dataInicio") java.time.LocalDate dataInicio,
      @Param("dataFim") java.time.LocalDate dataFim,
      @Param("tipo") String tipo,
      @Param("categoriaId") Long categoriaId,
      Pageable pageable);

  @Query(
      "select l from Lancamento l where l.id = :id and l.empresa.id = :empresaId"
          + " and l.usuario.id = :usuarioId")
  java.util.Optional<Lancamento> findByIdAndEmpresaIdAndUsuarioId(
      @Param("id") Long id, @Param("empresaId") Long empresaId, @Param("usuarioId") Long usuarioId);

  /** Quais das chaves informadas já estão gravadas em lançamentos do usuário. */
  @Query(
      "select l.chaveDedupe from Lancamento l where l.empresa.id = :empresaId"
          + " and l.usuario.id = :usuarioId and l.chaveDedupe in (:chaves)")
  List<String> findChavesDedupeByEmpresaIdAndUsuarioId(
      @Param("empresaId") Long empresaId,
      @Param("usuarioId") Long usuarioId,
      @Param("chaves") Collection<String> chaves);
}
