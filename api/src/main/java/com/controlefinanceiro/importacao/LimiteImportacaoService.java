package com.controlefinanceiro.importacao;

import com.controlefinanceiro.ai.AiUsoRepository;
import com.controlefinanceiro.common.Relogio;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Teto de uso da importação de PDF por usuário. Cada arquivo custa chamadas pagas de IA (até 3
 * tentativas na cascata, 8000 tokens de saída), e sem teto um usuário (ou script) em laço gastaria
 * sem limite. Checado ANTES de ler o PDF.
 *
 * <ul>
 *   <li><b>Arquivos:</b> {@code importacao.limite.arquivos-por-hora} e {@code arquivos-por-dia} por
 *       usuário (em memória, por instância).
 *   <li><b>Custo:</b> o custo de extração do dia (America/Sao_Paulo) já gravado em {@code
 *       ai_uso_diario} não pode ter passado de {@code importacao.limite.custo-diario-usd} (por
 *       usuário) e {@code importacao.limite.custo-diario-global-usd} (global). Vêm do banco, então
 *       sobrevivem a reinício.
 * </ul>
 *
 * <p>Os tetos de custo são <b>soft limits</b>: o custo só entra no banco depois da análise, então
 * requisições concorrentes (ou instâncias distintas) podem iniciar juntas antes do registro. Um
 * limite hard exigiria reserva atômica de orçamento, fora deste lote.
 */
@Component
public class LimiteImportacaoService {

  static final String OPERACAO_EXTRACAO = "extracao";

  private final Map<Long, Deque<Instant>> arquivosPorUsuario = new ConcurrentHashMap<>();
  private final AiUsoRepository usoRepository;
  private final Relogio relogio;
  private final int arquivosPorHora;
  private final int arquivosPorDia;
  private final BigDecimal custoDiarioUsd;
  private final BigDecimal custoDiarioGlobalUsd;

  public LimiteImportacaoService(
      AiUsoRepository usoRepository,
      Relogio relogio,
      @Value("${importacao.limite.arquivos-por-hora:20}") int arquivosPorHora,
      @Value("${importacao.limite.arquivos-por-dia:60}") int arquivosPorDia,
      @Value("${importacao.limite.custo-diario-usd:0.50}") BigDecimal custoDiarioUsd,
      @Value("${importacao.limite.custo-diario-global-usd:5.00}") BigDecimal custoDiarioGlobalUsd) {
    this.usoRepository = usoRepository;
    this.relogio = relogio;
    this.arquivosPorHora = arquivosPorHora;
    this.arquivosPorDia = arquivosPorDia;
    this.custoDiarioUsd = custoDiarioUsd;
    this.custoDiarioGlobalUsd = custoDiarioGlobalUsd;
  }

  /** Reserva {@code quantidade} arquivos para o usuário ou lança 429. */
  public void reservar(Long empresaId, Long usuarioId, int quantidade) {
    if (empresaId == null || usuarioId == null) {
      return;
    }
    if (quantidade <= 0) {
      return;
    }
    verificarOrcamento(empresaId, usuarioId);

    Instant agora = relogio.agora().toInstant();
    Deque<Instant> envios = arquivosPorUsuario.computeIfAbsent(usuarioId, k -> new ArrayDeque<>());
    synchronized (envios) {
      limparAntigos(envios, agora);
      Instant umaHoraAtras = agora.minus(Duration.ofHours(1));
      long naUltimaHora = envios.stream().filter(e -> !e.isBefore(umaHoraAtras)).count();
      if (naUltimaHora + quantidade > arquivosPorHora) {
        throw new LimiteImportacaoExcedidoException(
            "Muitos arquivos em pouco tempo. Aguarde um pouco e tente novamente.");
      }
      if (envios.size() + quantidade > arquivosPorDia) {
        throw new LimiteImportacaoExcedidoException(
            "Você atingiu o limite diário de importações. Tente novamente amanhã.",
            segundosAteAmanha());
      }
      for (int i = 0; i < quantidade; i++) {
        envios.addLast(agora);
      }
    }
  }

  /** Reserva um arquivo (usado no fluxo por arquivo, M1). */
  public void reservarUm(Long empresaId, Long usuarioId) {
    reservar(empresaId, usuarioId, 1);
  }

  /** Libera cota de arquivo reservada (L1): não custou, ou falhou antes de custo. */
  public void liberar(Long usuarioId, int quantidade) {
    if (usuarioId == null || quantidade <= 0) {
      return;
    }
    Deque<Instant> envios = arquivosPorUsuario.get(usuarioId);
    if (envios == null) {
      return;
    }
    synchronized (envios) {
      for (int i = 0; i < quantidade && !envios.isEmpty(); i++) {
        envios.removeLast();
      }
    }
  }

  /**
   * Verifica se ainda há orçamento (usuário e global). Não consome cota de contagem. Lança 429 se
   * estourou.
   */
  public void verificarOrcamento(Long empresaId, Long usuarioId) {
    BigDecimal custoHoje =
        usoRepository.custoDoDia(empresaId, usuarioId, relogio.hoje(), OPERACAO_EXTRACAO);
    if (custoHoje.compareTo(custoDiarioUsd) >= 0) {
      throw new LimiteImportacaoExcedidoException(
          "Você atingiu o limite diário de importações. Tente novamente amanhã.",
          segundosAteAmanha());
    }
    BigDecimal custoGlobalHoje = usoRepository.custoGlobalDoDia(relogio.hoje(), OPERACAO_EXTRACAO);
    if (custoGlobalHoje.compareTo(custoDiarioGlobalUsd) >= 0) {
      throw new LimiteImportacaoExcedidoException(
          "Limite diário de importações do sistema atingido. Tente novamente amanhã.",
          segundosAteAmanha());
    }
  }

  private long segundosAteAmanha() {
    Instant meiaNoite = relogio.hoje().plusDays(1).atStartOfDay(Relogio.FUSO).toInstant();
    return Math.max(1, Duration.between(relogio.instante(), meiaNoite).getSeconds());
  }

  private void limparAntigos(Deque<Instant> envios, Instant agora) {
    Instant umDiaAtras = agora.minus(Duration.ofDays(1));
    while (!envios.isEmpty() && envios.peekFirst().isBefore(umDiaAtras)) {
      envios.removeFirst();
    }
  }
}
