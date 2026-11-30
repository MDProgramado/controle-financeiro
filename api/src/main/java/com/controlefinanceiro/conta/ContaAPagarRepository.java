package com.controlefinanceiro.conta;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Repositório de contas a pagar, escalonado por empresa_id e usuario_id do token. */
@Repository
public interface ContaAPagarRepository extends JpaRepository<ContaAPagar, Long> {

  @Query(
      "select c from ContaAPagar c where c.empresa.id = :empresaId"
          + " and c.usuario.id = :usuarioId order by c.vencimento asc")
  List<ContaAPagar> findByEmpresaIdAndUsuarioIdOrderByVencimento(
      @Param("empresaId") Long empresaId, @Param("usuarioId") Long usuarioId);

  @Query(
      "select c from ContaAPagar c where c.id = :id and c.empresa.id = :empresaId"
          + " and c.usuario.id = :usuarioId")
  java.util.Optional<ContaAPagar> findByIdAndEmpresaIdAndUsuarioId(
      @Param("id") Long id, @Param("empresaId") Long empresaId, @Param("usuarioId") Long usuarioId);

  @Query(
      "select c from ContaAPagar c left join fetch c.categoria where c.empresa.id = :empresaId"
          + " and c.usuario.id = :usuarioId"
          + " and (:pago is null or c.pago = :pago)"
          + " and (:vencimentoDe is null or c.vencimento >= :vencimentoDe)"
          + " and (:vencimentoAte is null or c.vencimento <= :vencimentoAte)"
          + " order by c.vencimento asc nulls last, c.id asc")
  List<ContaAPagar> findByEmpresaIdAndUsuarioIdAndFiltros(
      @Param("empresaId") Long empresaId,
      @Param("usuarioId") Long usuarioId,
      @Param("pago") Boolean pago,
      @Param("vencimentoDe") LocalDate vencimentoDe,
      @Param("vencimentoAte") LocalDate vencimentoAte);

  /**
   * Contas da fatura num estado (pagas ou não), travadas para escrita na ordem do id: pagar ou
   * desfazer a fatura em duas abas ao mesmo tempo não grava em dobro nem entra em deadlock.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select c from ContaAPagar c where c.faturaId = :faturaId and c.empresa.id = :empresaId"
          + " and c.usuario.id = :usuarioId and c.pago = :pago order by c.id")
  List<ContaAPagar> travarDaFatura(
      @Param("faturaId") Long faturaId,
      @Param("empresaId") Long empresaId,
      @Param("usuarioId") Long usuarioId,
      @Param("pago") boolean pago);

  /** Quantas contas do usuário ainda apontam para o lançamento. */
  @Query(
      "select count(c) from ContaAPagar c where c.lancamentoId = :lancamentoId"
          + " and c.empresa.id = :empresaId and c.usuario.id = :usuarioId")
  long contarPorLancamento(
      @Param("lancamentoId") Long lancamentoId,
      @Param("empresaId") Long empresaId,
      @Param("usuarioId") Long usuarioId);

  /** Resumo das contas de cada fatura do usuário: [faturaId, itens, pagos, soma dos valores]. */
  @Query(
      "select c.faturaId, count(c), sum(case when c.pago = true then 1 else 0 end), sum(c.valor)"
          + " from ContaAPagar c where c.faturaId is not null and c.empresa.id = :empresaId"
          + " and c.usuario.id = :usuarioId group by c.faturaId")
  List<Object[]> resumoPorFatura(
      @Param("empresaId") Long empresaId, @Param("usuarioId") Long usuarioId);
}
