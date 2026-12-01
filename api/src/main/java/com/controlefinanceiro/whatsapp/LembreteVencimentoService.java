package com.controlefinanceiro.whatsapp;

import com.controlefinanceiro.ai.RespostasIa;
import com.controlefinanceiro.conta.ContaAPagarRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Lembrete diário, pelo WhatsApp, das contas a pagar em aberto: as vencidas há até {@code
 * contas.lembrete.dias-vencidas} dias (padrão 30) e as que vencem de hoje até {@code
 * contas.lembrete.dias-antes} dias (padrão 3). O limite das vencidas evita que uma conta esquecida
 * (por exemplo, paga fora do app e não baixada) gere lembrete todo dia para sempre.
 *
 * <ul>
 *   <li>Só para quem ligou o opt-in no telefone ({@code usuario_telefone.lembrete_vencimento}).
 *   <li>Template aprovado da Meta ({@code WHATSAPP_TEMPLATE_LEMBRETE}); vazio = nada é enviado (log
 *       INFO). Parâmetros: {{1}} quantidade, {{2}} total em R$, {{3}} data limite (dd/mm/aaaa,
 *       inclusive). Nenhuma descrição de conta sai no lembrete (minimização: o texto livre fica no
 *       app).
 *   <li>No máximo 1 por usuário por dia: reserva em {@code whatsapp_lembrete_enviado} (chave
 *       usuário + dia) antes de enviar. Só uma recusa certa da Meta (4xx) apaga a reserva, para uma
 *       nova execução no mesmo dia (a da inicialização) tentar de novo. Timeout ou 5xx mantêm a
 *       reserva: a mensagem pode ter saído e reenviar duplicaria. Se o processo morrer entre a
 *       reserva e o envio, o usuário fica sem lembrete naquele dia (falha segura).
 *   <li>A fatura do cartão conta como uma conta só, não um item por compra.
 *   <li>O envio acontece fora de transação: nada fica travado esperando a Meta.
 * </ul>
 */
@Service
public class LembreteVencimentoService {

  private static final Logger LOG = LoggerFactory.getLogger(LembreteVencimentoService.class);

  private static final java.time.format.DateTimeFormatter DATA_BR =
      java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");

  /** Controle diário guardado por este tempo (só serve para o "1 por dia"). */
  static final int DIAS_DE_RETENCAO_DO_CONTROLE = 30;

  private final UsuarioTelefoneRepository telefoneRepository;
  private final ContaAPagarRepository contaRepository;
  private final WhatsappEnvioService envioService;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transacao;
  private final String template;
  private final int diasAntes;
  private final int diasVencidas;

  public LembreteVencimentoService(
      UsuarioTelefoneRepository telefoneRepository,
      ContaAPagarRepository contaRepository,
      WhatsappEnvioService envioService,
      JdbcTemplate jdbc,
      TransactionTemplate transacao,
      @Value("${whatsapp.template-lembrete:}") String template,
      @Value("${contas.lembrete.dias-antes:3}") int diasAntes,
      @Value("${contas.lembrete.dias-vencidas:30}") int diasVencidas) {
    this.telefoneRepository = telefoneRepository;
    this.contaRepository = contaRepository;
    this.envioService = envioService;
    this.jdbc = jdbc;
    this.transacao = transacao;
    this.template = template == null ? "" : template.trim();
    this.diasAntes = Math.max(0, diasAntes);
    this.diasVencidas = Math.max(0, diasVencidas);
  }

  /** Resultado de uma execução (para log e testes). */
  public record Execucao(int enviados, int jaEnviadosHoje, int semContas, int falhas) {}

  /**
   * Envia os lembretes do dia.
   *
   * @param hoje data de hoje em America/Sao_Paulo (do {@code Relogio})
   */
  public Execucao enviar(LocalDate hoje) {
    if (template.isEmpty()) {
      LOG.info("Lembrete de vencimento desligado: WHATSAPP_TEMPLATE_LEMBRETE vazio");
      return new Execucao(0, 0, 0, 0);
    }
    if (!envioService.isConfigurado()) {
      LOG.info("Lembrete de vencimento não enviado: WhatsApp não configurado");
      return new Execucao(0, 0, 0, 0);
    }
    // Retenção: o controle só precisa do dia atual; linhas antigas saem.
    jdbc.update(
        "DELETE FROM whatsapp_lembrete_enviado WHERE dia < ?",
        java.sql.Date.valueOf(hoje.minusDays(DIAS_DE_RETENCAO_DO_CONTROLE)));
    List<UsuarioTelefone> telefones = transacao.execute(s -> telefoneRepository.comLembreteAtivo());
    Set<Long> usuariosVistos = new HashSet<>();
    int enviados = 0;
    int jaEnviados = 0;
    int semContas = 0;
    int falhas = 0;
    for (UsuarioTelefone telefone : telefones == null ? List.<UsuarioTelefone>of() : telefones) {
      Long usuarioId = telefone.getUsuario().getId();
      if (!usuariosVistos.add(usuarioId)) {
        continue; // um lembrete por usuário: só o telefone verificado mais recente
      }
      try {
        switch (enviarPara(telefone, hoje)) {
          case ENVIADO -> enviados++;
          case JA_ENVIADO -> jaEnviados++;
          case SEM_CONTAS -> semContas++;
          case FALHA -> falhas++;
        }
      } catch (RuntimeException e) {
        // Um usuário com problema não impede os outros.
        falhas++;
        LOG.warn("Lembrete de vencimento falhou para um usuário: {}", e.getClass().getSimpleName());
      }
    }
    LOG.info(
        "Lembrete de vencimento: {} enviados, {} já enviados hoje, {} sem contas, {} falhas",
        enviados,
        jaEnviados,
        semContas,
        falhas);
    return new Execucao(enviados, jaEnviados, semContas, falhas);
  }

  private enum Resultado {
    ENVIADO,
    JA_ENVIADO,
    SEM_CONTAS,
    FALHA
  }

  private Resultado enviarPara(UsuarioTelefone telefone, LocalDate hoje) {
    Long empresaId = telefone.getEmpresa().getId();
    Long usuarioId = telefone.getUsuario().getId();
    LocalDate de = hoje.minusDays(diasVencidas);
    LocalDate ate = hoje.plusDays(diasAntes);

    Object[] resumo =
        transacao
            .execute(s -> contaRepository.resumoEmAberto(empresaId, usuarioId, de, ate))
            .get(0);
    long quantidade = ((Number) resumo[0]).longValue();
    if (quantidade == 0) {
      return Resultado.SEM_CONTAS;
    }
    BigDecimal total = (BigDecimal) resumo[1];

    // Reserva o dia (commit imediato): outra execução simultânea não envia em dobro.
    int reservou =
        jdbc.update(
            "INSERT INTO whatsapp_lembrete_enviado (usuario_id, dia, empresa_id)"
                + " VALUES (?, ?, ?) ON CONFLICT (usuario_id, dia) DO NOTHING",
            usuarioId,
            java.sql.Date.valueOf(hoje),
            empresaId);
    if (reservou == 0) {
      return Resultado.JA_ENVIADO;
    }

    WhatsappEnvioService.ResultadoEnvio resultado =
        envioService.enviarTemplate(
            telefone.getNumeroE164(),
            template,
            List.of(
                String.valueOf(quantidade), RespostasIa.formatarMoeda(total), ate.format(DATA_BR)));
    if (resultado == WhatsappEnvioService.ResultadoEnvio.ACEITO) {
      return Resultado.ENVIADO;
    }
    if (resultado == WhatsappEnvioService.ResultadoEnvio.RECUSADO) {
      jdbc.update(
          "DELETE FROM whatsapp_lembrete_enviado WHERE usuario_id = ? AND dia = ?",
          usuarioId,
          java.sql.Date.valueOf(hoje));
    }
    return Resultado.FALHA;
  }
}
