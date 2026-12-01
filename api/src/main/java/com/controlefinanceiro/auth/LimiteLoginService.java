package com.controlefinanceiro.auth;

import com.controlefinanceiro.common.MuitasTentativasException;
import com.controlefinanceiro.common.Relogio;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Freio de força bruta no login por senha, por e-mail: {@value #FALHAS_POR_EMAIL} tentativas sem
 * sucesso em {@link #JANELA} bloqueiam a senha daquele e-mail até a mais antiga sair da janela.
 *
 * <ul>
 *   <li><b>Reserva atômica:</b> a tentativa conta ANTES do BCrypt (~250 ms), sob a mesma trava da
 *       checagem. Rajadas em paralelo não passam das 5.
 *   <li><b>Sucesso zera</b> o e-mail. O login com Google segue funcionando durante o bloqueio.
 *   <li><b>Sem teto por IP aqui:</b> a API só vê o IP do proxy/BFF (todo mundo cairia no mesmo
 *       balde e um atacante bloquearia o login de todos). O limite por IP do usuário fica no BFF.
 *   <li><b>Memória limitada:</b> no máximo {@value #MAXIMO_EMAILS} e-mails acompanhados; acima
 *       disso, sai o acompanhado há mais tempo sem tentativa (LRU).
 *   <li>Por instância, em memória: ok com 1 instância na Render. Nunca guarda senha; o e-mail é só
 *       chave do mapa (não vai para log).
 * </ul>
 *
 * <p>Compromisso conhecido (ASVS 2.2.1, bloqueio suave): quem sabe o e-mail consegue travar o login
 * por senha daquele e-mail por 15 min.
 */
@Component
public class LimiteLoginService {

  static final int FALHAS_POR_EMAIL = 5;
  static final Duration JANELA = Duration.ofMinutes(15);
  static final int MAXIMO_EMAILS = 50_000;

  private static final String MENSAGEM =
      "Muitas tentativas de login. Aguarde alguns minutos e tente novamente.";

  private final Map<String, Deque<Instant>> tentativasPorEmail =
      new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Deque<Instant>> maisAntigo) {
          return size() > MAXIMO_EMAILS;
        }
      };

  private final Relogio relogio;

  public LimiteLoginService(Relogio relogio) {
    this.relogio = relogio;
  }

  /**
   * Reserva uma tentativa para o e-mail; com {@value #FALHAS_POR_EMAIL} já na janela, lança 429. A
   * tentativa reservada conta como falha até {@link #registrarSucesso}.
   */
  public void reservarTentativa(String emailNormalizado) {
    Instant agora = relogio.agora().toInstant();
    synchronized (tentativasPorEmail) {
      Deque<Instant> tentativas =
          tentativasPorEmail.computeIfAbsent(emailNormalizado, k -> new ArrayDeque<>());
      Instant limite = agora.minus(JANELA);
      while (!tentativas.isEmpty() && tentativas.peekFirst().isBefore(limite)) {
        tentativas.removeFirst();
      }
      if (tentativas.size() >= FALHAS_POR_EMAIL) {
        throw new MuitasTentativasException(MENSAGEM);
      }
      tentativas.addLast(agora);
    }
  }

  public void registrarSucesso(String emailNormalizado) {
    synchronized (tentativasPorEmail) {
      tentativasPorEmail.remove(emailNormalizado);
    }
  }

  int emailsAcompanhados() {
    synchronized (tentativasPorEmail) {
      return tentativasPorEmail.size();
    }
  }
}
