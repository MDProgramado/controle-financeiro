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
 *       ai_uso_diario} não pode ter passado de {@code importacao.limite.custo-diario-usd}. Esse vem
 *       do banco, então sobrevive a reinício.
 * </ul>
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

  public LimiteImportacaoService(
      AiUsoRepository usoRepository,
      Relogio relogio,
      @Value("${importacao.limite.arquivos-por-hora:20}") int arquivosPorHora,
      @Value("${importacao.limite.arquivos-por-dia:60}") int arquivosPorDia,
      @Value("${importacao.limite.custo-diario-usd:0.50}") BigDecimal custoDiarioUsd) {
    this.usoRepository = usoRepository;
    this.relogio = relogio;
    this.arquivosPorHora = arquivosPorHora;
    this.arquivosPorDia = arquivosPorDia;
    this.custoDiarioUsd = custoDiarioUsd;
  }

  /** Reserva {@code quantidade} arquivos para o usuário ou lança 429. */
  public void reservar(Long empresaId, Long usuarioId, int quantidade) {
    if (empresaId == null || usuarioId == null) {
      return;
    }
    BigDecimal custoHoje =
        usoRepository.custoDoDia(empresaId, usuarioId, relogio.hoje(), OPERACAO_EXTRACAO);
    if (custoHoje.compareTo(custoDiarioUsd) >= 0) {
      throw new LimiteImportacaoExcedidoException(
          "Você atingiu o limite diário de importações. Tente novamente amanhã.");
    }

    Instant agora = relogio.agora().toInstant();
    Deque<Instant> envios = arquivosPorUsuario.computeIfAbsent(usuarioId, k -> new ArrayDeque<>());
    synchronized (envios) {
      Instant umDiaAtras = agora.minus(Duration.ofDays(1));
      while (!envios.isEmpty() && envios.peekFirst().isBefore(umDiaAtras)) {
        envios.removeFirst();
      }
      Instant umaHoraAtras = agora.minus(Duration.ofHours(1));
      long naUltimaHora = envios.stream().filter(e -> !e.isBefore(umaHoraAtras)).count();
      if (naUltimaHora + quantidade > arquivosPorHora) {
        throw new LimiteImportacaoExcedidoException(
            "Muitos arquivos em pouco tempo. Aguarde um pouco e tente novamente.");
      }
      if (envios.size() + quantidade > arquivosPorDia) {
        throw new LimiteImportacaoExcedidoException(
            "Você atingiu o limite diário de importações. Tente novamente amanhã.");
      }
      for (int i = 0; i < quantidade; i++) {
        envios.addLast(agora);
      }
    }
  }
}
