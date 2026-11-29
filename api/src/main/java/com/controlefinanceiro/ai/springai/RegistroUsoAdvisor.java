package com.controlefinanceiro.ai.springai;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.model.ChatResponse;

/**
 * Registra a resposta de CADA chamada ao modelo dentro do loop de ferramentas.
 *
 * <p>O {@link ToolCallingAdvisor} devolve um uso agregado do loop ({@code UsageCalculator}): soma
 * os tokens, mas descarta o uso nativo, onde vem o {@code usage.cost} da OpenRouter. Por isso o
 * custo de toda resposta que chamou ferramenta saía zero. Este advisor fica logo depois do {@link
 * ToolCallingAdvisor} na cadeia, então é chamado uma vez por volta do loop, perto do modelo, e
 * guarda a resposta crua de cada chamada (com tokens, custo nativo e latência do modelo).
 *
 * <p>O destino viaja no contexto da requisição ({@link #CHAVE}, via {@code advisors(a ->
 * a.param(...))}): o advisor não guarda estado entre requisições.
 */
public final class RegistroUsoAdvisor implements CallAdvisor {

  /** Chave do {@link Registro} no contexto da requisição. */
  public static final String CHAVE = "controlefinanceiro.registro-uso";

  private final int ordem;

  public RegistroUsoAdvisor(int ordem) {
    this.ordem = ordem;
  }

  /** Uma chamada ao modelo: a resposta crua e quanto o modelo levou para responder. */
  public record Chamada(ChatResponse resposta, Duration duracao) {}

  /** Chamadas ao modelo de UMA requisição do ChatClient. */
  public static final class Registro {
    private final List<Chamada> chamadas = new ArrayList<>();

    synchronized void adicionar(Chamada chamada) {
      chamadas.add(chamada);
    }

    public synchronized List<Chamada> chamadas() {
      return List.copyOf(chamadas);
    }
  }

  /**
   * Advisors do loop de ferramentas: o {@link ToolCallingAdvisor} (do builder da autoconfiguração,
   * com os limites {@code spring.ai.tools.limits.*}) e este registro logo depois.
   *
   * <p>O {@link ToolCallingAdvisor} vai explícito porque o ChatClient só o registra sozinho quando
   * não há outro; e, ao registrar, desliga o histórico interno da conversa se existir advisor
   * depois dele. Aqui o histórico fica ligado, como no registro automático sem advisors depois.
   */
  public static List<Advisor> doLoopDeFerramentas(ToolCallingAdvisor.Builder<?> ferramentas) {
    ToolCallingAdvisor loop = ferramentas.copy().conversationHistoryEnabled(true).build();
    return List.of(loop, new RegistroUsoAdvisor(loop.getOrder() + 1));
  }

  /** Liga o {@link Registro} à requisição. */
  public static void registrarEm(ChatClient.AdvisorSpec spec, Registro registro) {
    spec.param(CHAVE, registro);
  }

  @Override
  public ChatClientResponse adviseCall(ChatClientRequest requisicao, CallAdvisorChain cadeia) {
    long inicio = System.nanoTime();
    ChatClientResponse resposta = cadeia.nextCall(requisicao);
    if (requisicao.context().get(CHAVE) instanceof Registro registro
        && resposta != null
        && resposta.chatResponse() != null) {
      registro.adicionar(
          new Chamada(resposta.chatResponse(), Duration.ofNanos(System.nanoTime() - inicio)));
    }
    return resposta;
  }

  @Override
  public String getName() {
    return "registroUso";
  }

  @Override
  public int getOrder() {
    return ordem;
  }
}
