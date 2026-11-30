package com.controlefinanceiro.conta;

import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Gera as contas a pagar das contas fixas. Idempotente pelo banco: a conta de cada (recorrente,
 * competência) entra com {@code INSERT ... ON CONFLICT DO NOTHING} no índice único, então rodar
 * duas vezes (ou em duas instâncias) não duplica. Recupera atraso: gera todas as competências cujo
 * vencimento já entrou na janela de {@link CalendarioRecorrente#ANTECEDENCIA_DIAS} dias (a Render
 * pode hibernar e o cron não disparar).
 */
@Service
public class ContaRecorrenteGerador {

  private static final Logger LOG = LoggerFactory.getLogger(ContaRecorrenteGerador.class);

  /** Trava de segurança contra laço: no máximo 2 anos de atraso numa execução. */
  private static final int MAXIMO_COMPETENCIAS_POR_EXECUCAO = 24;

  static final String ORIGEM_RECORRENTE = "RECORRENTE";

  private final ContaRecorrenteRepository repository;
  private final EntityManager entityManager;
  private final TransactionTemplate transacao;

  public ContaRecorrenteGerador(
      ContaRecorrenteRepository repository,
      EntityManager entityManager,
      PlatformTransactionManager transactionManager) {
    this.repository = repository;
    this.entityManager = entityManager;
    this.transacao = new TransactionTemplate(transactionManager);
  }

  /**
   * Gera o que estiver na janela para todas as recorrentes ativas, uma transação por recorrente: a
   * falha de uma é logada e não desfaz as outras.
   *
   * @return quantas contas novas foram criadas
   */
  public int gerarPendentes(LocalDate hoje) {
    int geradas = 0;
    // Uma competência c entra quando vencimento(c) - 10 <= hoje; como vencimento(c) >= c, basta
    // olhar as recorrentes com próxima competência <= hoje + 10.
    for (Long id : repository.idsParaGerar(hoje.plusDays(CalendarioRecorrente.ANTECEDENCIA_DIAS))) {
      try {
        Integer n =
            transacao.execute(
                status -> repository.travarAtiva(id).map(r -> gerar(r, hoje)).orElse(0));
        geradas += n == null ? 0 : n;
      } catch (RuntimeException e) {
        Throwable raiz = e;
        while (raiz.getCause() != null && raiz.getCause() != raiz) {
          raiz = raiz.getCause();
        }
        // Mensagem da causa raiz (SQLState/constraint, sem dados pessoais) para dar diagnóstico.
        LOG.warn(
            "Conta fixa {}: falha ao gerar a conta a pagar ({}: {})",
            id,
            raiz.getClass().getSimpleName(),
            raiz.getMessage());
        LOG.debug("Conta fixa {}: detalhe da falha", id, e);
      }
    }
    return geradas;
  }

  /**
   * Gera as competências da recorrente que já estão na janela e avança a próxima geração. Precisa
   * de transação aberta (a do chamador) e da recorrente gerenciada.
   */
  public int gerar(ContaRecorrente r, LocalDate hoje) {
    int geradas = 0;
    for (int i = 0;
        i < MAXIMO_COMPETENCIAS_POR_EXECUCAO
            && CalendarioRecorrente.deveGerar(r.getProximaGeracao(), r.getDiaVencimento(), hoje);
        i++) {
      LocalDate competencia = r.getProximaGeracao();
      geradas +=
          entityManager
              .createNativeQuery(
                  "INSERT INTO conta_a_pagar (empresa_id, usuario_id, categoria_id, descricao,"
                      + " valor, data, vencimento, origem, recorrente_id, competencia)"
                      + " VALUES (:empresa, :usuario, :categoria, :descricao, :valor, :data,"
                      + " :vencimento, :origem, :recorrente, :competencia)"
                      + " ON CONFLICT (recorrente_id, competencia) WHERE recorrente_id IS NOT NULL"
                      + " DO NOTHING")
              .setParameter("empresa", r.getEmpresa().getId())
              .setParameter("usuario", r.getUsuario().getId())
              .setParameter("categoria", r.getCategoria().getId())
              .setParameter("descricao", r.getDescricao())
              .setParameter("valor", r.getValor())
              .setParameter("data", hoje)
              .setParameter(
                  "vencimento", CalendarioRecorrente.vencimento(competencia, r.getDiaVencimento()))
              .setParameter("origem", ORIGEM_RECORRENTE)
              .setParameter("recorrente", r.getId())
              .setParameter("competencia", competencia)
              .executeUpdate();
      r.setProximaGeracao(competencia.plusMonths(1));
    }
    return geradas;
  }
}
