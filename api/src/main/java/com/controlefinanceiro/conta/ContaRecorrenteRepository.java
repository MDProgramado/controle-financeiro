package com.controlefinanceiro.conta;

import com.controlefinanceiro.common.ConsultaDeJobSemTenant;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Contas fixas, escalonadas por empresa_id e usuario_id do token. */
@Repository
public interface ContaRecorrenteRepository extends JpaRepository<ContaRecorrente, Long> {

  @Query(
      "select r from ContaRecorrente r left join fetch r.categoria where r.empresa.id = :empresaId"
          + " and r.usuario.id = :usuarioId order by r.diaVencimento, r.id")
  List<ContaRecorrente> listar(
      @Param("empresaId") Long empresaId, @Param("usuarioId") Long usuarioId);

  /** Para alterar: trava a linha (o job pode estar gerando ao mesmo tempo). */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select r from ContaRecorrente r where r.id = :id and r.empresa.id = :empresaId"
          + " and r.usuario.id = :usuarioId")
  Optional<ContaRecorrente> travar(
      @Param("id") Long id, @Param("empresaId") Long empresaId, @Param("usuarioId") Long usuarioId);

  /**
   * Job (sem token): ids das ativas cuja próxima competência já pode ter chegado. Filtro largo pelo
   * mês; a janela exata de 10 dias é decidida por {@link CalendarioRecorrente#deveGerar}. Cada
   * conta gerada sai com a empresa e o usuário da própria recorrente.
   */
  @ConsultaDeJobSemTenant("ContaRecorrenteJob: varre as recorrentes ativas de todos os tenants")
  @Query(
      "select r.id from ContaRecorrente r where r.ativo = true and r.proximaGeracao <= :limite"
          // Usuário desativado não acumula contas novas.
          + " and r.usuario.ativo = true")
  List<Long> idsParaGerar(@Param("limite") LocalDate limite);

  /** Job: trava a recorrente para gerar (duas execuções ao mesmo tempo não avançam em dobro). */
  @ConsultaDeJobSemTenant("ContaRecorrenteJob: gera a conta com a empresa/usuário da recorrente")
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select r from ContaRecorrente r where r.id = :id and r.ativo = true"
          + " and r.usuario.ativo = true")
  Optional<ContaRecorrente> travarAtiva(@Param("id") Long id);
}
