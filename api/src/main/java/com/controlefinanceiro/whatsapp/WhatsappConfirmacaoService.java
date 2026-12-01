package com.controlefinanceiro.whatsapp;

import com.controlefinanceiro.ai.RespostasIa;
import com.controlefinanceiro.common.Relogio;
import com.controlefinanceiro.conta.ContaAPagarCadastroService;
import com.controlefinanceiro.conta.ContaAPagarRequest;
import com.controlefinanceiro.lancamento.LancamentoRequest;
import com.controlefinanceiro.lancamento.LancamentoService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Confirmação/cancelamento de pendências WhatsApp em transação curta.
 *
 * <p>Nenhum envio para a Meta deve ocorrer dentro destas transações; o chamador envia após commit.
 * A categoria do lançamento é a resolvida na proposta ({@link CategoriaDaProposta}); pendência
 * antiga, sem categoria gravada, é resolvida aqui pelo mesmo caminho.
 */
@Service
public class WhatsappConfirmacaoService {

  static final String TODOS = "todos";

  /** Chave, na proposta, da mensagem de origem: o "todos" vale só para o lote do último resumo. */
  static final String LOTE = "lote";

  /** Chave, na proposta, do tipo de pendência; ausente = lançamento (pendências anteriores). */
  static final String PENDENCIA = "pendencia";

  /** Pendência de conta a pagar ("sim N" cria a conta, não um lançamento). */
  static final String PENDENCIA_CONTA = "CONTA";

  private static final DateTimeFormatter DATA_BR = DateTimeFormatter.ofPattern("dd/MM/yyyy");

  private final WhatsappConfirmacaoPendenteRepository confirmacaoRepository;
  private final UsuarioTelefoneRepository telefoneRepository;
  private final LancamentoService lancamentoService;
  private final CategoriaDaProposta categoriaDaProposta;
  private final Relogio relogio;
  private final ContaAPagarCadastroService contaCadastroService;

  /** Sem contas a pagar (testes só de lançamento). */
  public WhatsappConfirmacaoService(
      WhatsappConfirmacaoPendenteRepository confirmacaoRepository,
      UsuarioTelefoneRepository telefoneRepository,
      LancamentoService lancamentoService,
      CategoriaDaProposta categoriaDaProposta,
      Relogio relogio) {
    this(
        confirmacaoRepository,
        telefoneRepository,
        lancamentoService,
        categoriaDaProposta,
        relogio,
        null);
  }

  @Autowired
  public WhatsappConfirmacaoService(
      WhatsappConfirmacaoPendenteRepository confirmacaoRepository,
      UsuarioTelefoneRepository telefoneRepository,
      LancamentoService lancamentoService,
      CategoriaDaProposta categoriaDaProposta,
      Relogio relogio,
      ContaAPagarCadastroService contaCadastroService) {
    this.confirmacaoRepository = confirmacaoRepository;
    this.telefoneRepository = telefoneRepository;
    this.lancamentoService = lancamentoService;
    this.categoriaDaProposta = categoriaDaProposta;
    this.relogio = relogio;
    this.contaCadastroService = contaCadastroService;
  }

  /**
   * Cria as pendências de UMA mensagem numa transação só: ou todas, ou nenhuma (sem pendência órfã
   * se a segunda falhar). Devolve os ids na ordem das propostas.
   */
  @Transactional
  public List<Long> criarPendencias(
      UsuarioTelefone telefone, List<String> propostasJson, OffsetDateTime expiraEm) {
    List<Long> ids = new ArrayList<>();
    for (String proposta : propostasJson) {
      WhatsappConfirmacaoPendente pendencia = new WhatsappConfirmacaoPendente();
      pendencia.setUsuarioTelefone(telefone);
      pendencia.setProposta(proposta);
      pendencia.setExpiraEm(expiraEm);
      pendencia.setStatus("PENDENTE");
      ids.add(confirmacaoRepository.saveAndFlush(pendencia).getId());
    }
    return ids;
  }

  @Transactional
  public WhatsappConfirmacaoResultado processarConfirmacaoTexto(
      String messageId, String from, String texto) {
    UsuarioTelefone telefone = telefoneRepository.buscarRemetente(from).orElse(null);
    if (telefone == null) {
      return WhatsappConfirmacaoResultado.semEnvio("REJEITADA");
    }
    return processarConfirmacaoTexto(
        messageId, from, texto, telefone.getEmpresa().getId(), telefone.getUsuario().getId());
  }

  /** "sim", "não", "sim 12", "não 12", "sim todos" ou "não todos". */
  @Transactional
  public WhatsappConfirmacaoResultado processarConfirmacaoTexto(
      String messageId, String from, String texto, Long empresaId, Long usuarioId) {
    String[] partes = texto.trim().split("\\s+");
    String acao = partes[0].toLowerCase(java.util.Locale.ROOT);
    boolean cancelar = "não".equals(acao) || "nao".equals(acao);
    if (partes.length > 1 && TODOS.equalsIgnoreCase(partes[1])) {
      return cancelar
          ? cancelarTodos(from, empresaId, usuarioId)
          : confirmarTodos(messageId, from, empresaId, usuarioId);
    }
    Long confirmacaoId = null;
    try {
      if (partes.length > 1) {
        confirmacaoId = Long.parseLong(partes[1]);
      }
    } catch (NumberFormatException e) {
      return WhatsappConfirmacaoResultado.semEnvio("REJEITADA");
    }
    if (cancelar) {
      return cancelarLancamento(messageId, from, confirmacaoId, empresaId, usuarioId);
    }
    return confirmarLancamento(messageId, from, confirmacaoId, empresaId, usuarioId);
  }

  @Transactional
  public WhatsappConfirmacaoResultado confirmarLancamento(
      String messageId, String from, Long confirmacaoId) {
    UsuarioTelefone telefone = telefoneRepository.buscarRemetente(from).orElse(null);
    if (telefone == null) {
      return WhatsappConfirmacaoResultado.semEnvio("REJEITADA");
    }
    return confirmarLancamento(
        messageId,
        from,
        confirmacaoId,
        telefone.getEmpresa().getId(),
        telefone.getUsuario().getId());
  }

  @Transactional
  public WhatsappConfirmacaoResultado confirmarLancamento(
      String messageId, String from, Long confirmacaoId, Long empresaId, Long usuarioId) {
    Optional<UsuarioTelefone> telefoneOpt = telefoneDoRemetente(from, empresaId, usuarioId);
    if (telefoneOpt.isEmpty()) {
      return rejeicaoDeIdentidade(from);
    }
    Long telefoneId = telefoneOpt.get().getId();

    Optional<WhatsappConfirmacaoPendente> pendenciaOpt =
        buscarPendencia(telefoneId, confirmacaoId, empresaId, usuarioId);
    if (pendenciaOpt.isEmpty()) {
      return resultadoBusca(telefoneId, confirmacaoId, "sim");
    }
    WhatsappConfirmacaoPendente pendencia = pendenciaOpt.get();
    Long pendenciaId = pendencia.getId();
    OffsetDateTime agora = relogio.agora();
    boolean conta = ehConta(pendencia);
    String este = conta ? "Esta conta a pagar" : "Este lançamento";

    if (pendencia.getExpiraEm() != null && !pendencia.getExpiraEm().isAfter(agora)) {
      if (confirmacaoRepository.expirar(pendenciaId, telefoneId, agora) == 1) {
        return WhatsappConfirmacaoResultado.comEnvio(
            "EXPIRADA", este + " expirou. Envie novamente.");
      }
      return WhatsappConfirmacaoResultado.comEnvio(
          "DUPLICADA", este + (conta ? " já foi processada." : " já foi processado."));
    }

    if (confirmacaoRepository.confirmar(pendenciaId, telefoneId, agora) == 0) {
      return WhatsappConfirmacaoResultado.comEnvio(
          "DUPLICADA", este + (conta ? " já foi processada." : " já foi processado."));
    }
    String gravado = gravar(pendencia, empresaId, usuarioId, messageId);
    return WhatsappConfirmacaoResultado.comEnvio(
        "GRAVADA", (conta ? "Conta a pagar criada: " : "Lançamento gravado: ") + gravado + ".");
  }

  /**
   * "sim todos": grava todas as pendências do telefone, cada uma num lançamento. Pendência vencida
   * expira. Numa transação só: falha em uma não deixa metade gravada.
   */
  @Transactional
  public WhatsappConfirmacaoResultado confirmarTodos(
      String messageId, String from, Long empresaId, Long usuarioId) {
    Optional<UsuarioTelefone> telefoneOpt = telefoneDoRemetente(from, empresaId, usuarioId);
    if (telefoneOpt.isEmpty()) {
      return rejeicaoDeIdentidade(from);
    }
    Long telefoneId = telefoneOpt.get().getId();
    OffsetDateTime agora = relogio.agora();
    List<String> gravados = new ArrayList<>();
    boolean algumaConta = false;
    int expirados = 0;
    for (WhatsappConfirmacaoPendente p : pendentesDoUsuario(telefoneId, empresaId, usuarioId)) {
      if (p.getExpiraEm() != null && !p.getExpiraEm().isAfter(agora)) {
        expirados += confirmacaoRepository.expirar(p.getId(), telefoneId, agora);
        continue;
      }
      if (confirmacaoRepository.confirmar(p.getId(), telefoneId, agora) == 1) {
        // message_id_origem é único por empresa: um por pendência da mesma mensagem.
        String gravado = gravar(p, empresaId, usuarioId, messageId + "#" + p.getId());
        boolean conta = ehConta(p);
        algumaConta |= conta;
        gravados.add(conta ? "Conta a pagar: " + gravado : gravado);
      }
    }
    if (gravados.isEmpty()) {
      return expirados > 0
          ? WhatsappConfirmacaoResultado.comEnvio(
              "EXPIRADA", "Os lançamentos pendentes expiraram. Envie novamente.")
          : WhatsappConfirmacaoResultado.comEnvio("DUPLICADA", "Não há lançamentos pendentes.");
    }
    StringBuilder texto = new StringBuilder();
    if (algumaConta) {
      texto
          .append(gravados.size())
          .append(gravados.size() == 1 ? " item gravado:\n" : " itens gravados:\n");
    } else {
      texto
          .append(gravados.size())
          .append(gravados.size() == 1 ? " lançamento gravado:\n" : " lançamentos gravados:\n");
    }
    gravados.forEach(g -> texto.append("- ").append(g).append('\n'));
    if (expirados > 0) {
      texto.append(expirados).append(" expirado(s); envie de novo se quiser gravar.");
    }
    return WhatsappConfirmacaoResultado.comEnvio("GRAVADA", texto.toString().strip());
  }

  /** "não todos": cancela todas as pendências do telefone. */
  @Transactional
  public WhatsappConfirmacaoResultado cancelarTodos(String from, Long empresaId, Long usuarioId) {
    Optional<UsuarioTelefone> telefoneOpt = telefoneDoRemetente(from, empresaId, usuarioId);
    if (telefoneOpt.isEmpty()) {
      return rejeicaoDeIdentidade(from);
    }
    Long telefoneId = telefoneOpt.get().getId();
    int cancelados = 0;
    for (WhatsappConfirmacaoPendente p : pendentesDoUsuario(telefoneId, empresaId, usuarioId)) {
      cancelados += confirmacaoRepository.cancelar(p.getId(), telefoneId);
    }
    if (cancelados == 0) {
      return WhatsappConfirmacaoResultado.comEnvio("DUPLICADA", "Não há lançamentos pendentes.");
    }
    return WhatsappConfirmacaoResultado.comEnvio(
        "CANCELADA",
        (cancelados == 1 ? "1 lançamento cancelado" : cancelados + " lançamentos cancelados")
            + ". Nenhum valor foi gravado.");
  }

  @Transactional
  public WhatsappConfirmacaoResultado cancelarLancamento(
      String messageId, String from, Long confirmacaoId) {
    UsuarioTelefone telefone = telefoneRepository.buscarRemetente(from).orElse(null);
    if (telefone == null) {
      return WhatsappConfirmacaoResultado.semEnvio("REJEITADA");
    }
    return cancelarLancamento(
        messageId,
        from,
        confirmacaoId,
        telefone.getEmpresa().getId(),
        telefone.getUsuario().getId());
  }

  @Transactional
  public WhatsappConfirmacaoResultado cancelarLancamento(
      String messageId, String from, Long confirmacaoId, Long empresaId, Long usuarioId) {
    Optional<UsuarioTelefone> telefoneOpt = telefoneDoRemetente(from, empresaId, usuarioId);
    if (telefoneOpt.isEmpty()) {
      return rejeicaoDeIdentidade(from);
    }
    Long telefoneId = telefoneOpt.get().getId();

    Optional<WhatsappConfirmacaoPendente> pendenciaOpt =
        buscarPendencia(telefoneId, confirmacaoId, empresaId, usuarioId);
    if (pendenciaOpt.isEmpty()) {
      return resultadoBusca(telefoneId, confirmacaoId, "não");
    }

    boolean conta = ehConta(pendenciaOpt.get());
    if (confirmacaoRepository.cancelar(pendenciaOpt.get().getId(), telefoneId) == 1) {
      return WhatsappConfirmacaoResultado.comEnvio(
          "CANCELADA",
          conta
              ? "Conta a pagar cancelada. Nada foi criado."
              : "Lançamento cancelado. Nenhum valor foi gravado.");
    }
    return WhatsappConfirmacaoResultado.comEnvio(
        "DUPLICADA",
        conta ? "Esta conta a pagar já foi processada." : "Este lançamento já foi processado.");
  }

  /**
   * Grava o lançamento da pendência (já marcada CONFIRMADA) e devolve a descrição para o usuário.
   * Usa a categoria resolvida na proposta; pendência antiga, sem ela, resolve agora.
   */
  private String gravar(
      WhatsappConfirmacaoPendente pendencia,
      Long empresaId,
      Long usuarioId,
      String messageIdOrigem) {
    Map<String, Object> proposta = parseJson(pendencia.getProposta());
    if (PENDENCIA_CONTA.equals(proposta.get(PENDENCIA))) {
      return gravarConta(proposta, empresaId, usuarioId);
    }
    String tipo = (String) proposta.get("tipo");
    BigDecimal valor = new BigDecimal((String) proposta.get("valor"));
    LocalDate data = LocalDate.parse((String) proposta.get("data"));
    String descricao = (String) proposta.getOrDefault("descricao", "");
    Long categoriaId = paraLong(proposta.get("categoriaId"));
    String categoriaNome = (String) proposta.get("categoriaNome");
    // A categoria pode ter sido excluída ou mudado de tipo nas 24h da pendência: resolve de novo.
    if (categoriaId == null || !categoriaDaProposta.valida(empresaId, categoriaId, tipo)) {
      CategoriaDaProposta.Resolvida resolvida =
          categoriaDaProposta.resolver(empresaId, (String) proposta.get("categoriaSugerida"), tipo);
      categoriaId = resolvida.id();
      categoriaNome = resolvida.nome();
    }

    lancamentoService.criarComCanal(
        empresaId,
        usuarioId,
        new LancamentoRequest(categoriaId, tipo, valor, data, descricao),
        "WHATSAPP",
        messageIdOrigem);
    return ("ENTRADA".equals(tipo) ? "Entrada" : "Saída")
        + " de "
        + RespostasIa.formatarMoeda(valor)
        + " em "
        + data.format(DATA_BR)
        + (categoriaNome == null ? "" : " — " + categoriaNome);
  }

  /**
   * Cria a conta a pagar da pendência (já marcada CONFIRMADA; a troca de status é atômica, então
   * dois "sim" não criam a conta em dobro). Categoria de SAÍDA revalidada, como no lançamento.
   */
  private String gravarConta(Map<String, Object> proposta, Long empresaId, Long usuarioId) {
    if (contaCadastroService == null) {
      throw new IllegalStateException("Cadastro de contas a pagar indisponível");
    }
    String descricao = (String) proposta.get("descricao");
    BigDecimal valor = new BigDecimal((String) proposta.get("valor"));
    LocalDate vencimento = LocalDate.parse((String) proposta.get("vencimento"));
    Long categoriaId = paraLong(proposta.get("categoriaId"));
    String categoriaNome = (String) proposta.get("categoriaNome");
    if (categoriaId == null || !categoriaDaProposta.valida(empresaId, categoriaId, "SAIDA")) {
      CategoriaDaProposta.Resolvida resolvida =
          categoriaDaProposta.resolver(
              empresaId, (String) proposta.get("categoriaSugerida"), "SAIDA");
      categoriaId = resolvida.id();
      categoriaNome = resolvida.nome();
    }
    contaCadastroService.criar(
        empresaId,
        usuarioId,
        new ContaAPagarRequest(descricao, valor, vencimento, categoriaId, null, null));
    return descricao
        + " de "
        + RespostasIa.formatarMoeda(valor)
        + ", vence em "
        + vencimento.format(DATA_BR)
        + (categoriaNome == null ? "" : " — " + categoriaNome);
  }

  private boolean ehConta(WhatsappConfirmacaoPendente pendencia) {
    return PENDENCIA_CONTA.equals(parseJson(pendencia.getProposta()).get(PENDENCIA));
  }

  /**
   * Telefone do remetente, desde que pertença a esta empresa/usuário e a identidade seja válida.
   */
  private Optional<UsuarioTelefone> telefoneDoRemetente(
      String from, Long empresaId, Long usuarioId) {
    return telefoneRepository
        .buscarRemetente(from)
        .filter(this::identidadeValida)
        .filter(t -> Objects.equals(usuarioId, t.getUsuario().getId()))
        .filter(t -> Objects.equals(empresaId, t.getEmpresa().getId()));
  }

  /** Sem telefone: rejeita calado. Telefone de outra identidade: avisa que não está autorizado. */
  private WhatsappConfirmacaoResultado rejeicaoDeIdentidade(String from) {
    return telefoneRepository.buscarRemetente(from).isEmpty()
        ? WhatsappConfirmacaoResultado.semEnvio("REJEITADA")
        : WhatsappConfirmacaoResultado.comEnvio(
            "REJEITADA", "Este número não está autorizado para esta empresa/usuário.");
  }

  /**
   * Pendências do "todos": só as do lote do último resumo (a mensagem mais recente que gerou
   * pendências), nunca as de mensagens anteriores que o usuário não respondeu.
   */
  private List<WhatsappConfirmacaoPendente> pendentesDoUsuario(
      Long telefoneId, Long empresaId, Long usuarioId) {
    List<WhatsappConfirmacaoPendente> pendentes =
        confirmacaoRepository
            .findByUsuarioTelefoneIdAndStatusOrderByIdAsc(telefoneId, "PENDENTE")
            .stream()
            .filter(p -> pendenciaPertenceAoUsuario(p, telefoneId, empresaId, usuarioId))
            .toList();
    if (pendentes.isEmpty()) {
      return pendentes;
    }
    Object ultimoLote = parseJson(pendentes.get(pendentes.size() - 1).getProposta()).get(LOTE);
    if (ultimoLote == null) {
      // Pendência sem lote (anterior a esta versão): sozinha, como no "sim" sem id.
      return List.of(pendentes.get(pendentes.size() - 1));
    }
    return pendentes.stream()
        .filter(p -> ultimoLote.equals(parseJson(p.getProposta()).get(LOTE)))
        .toList();
  }

  private WhatsappConfirmacaoResultado resultadoBusca(
      Long telefoneId, Long confirmacaoId, String acao) {
    if (confirmacaoId != null) {
      return WhatsappConfirmacaoResultado.comEnvio(
          "REJEITADA", "Este lançamento já foi processado ou não pertence a este número.");
    }
    long pendentes =
        confirmacaoRepository.countByUsuarioTelefoneIdAndStatus(telefoneId, "PENDENTE");
    if (pendentes > 1) {
      return WhatsappConfirmacaoResultado.comEnvio(
          "REJEITADA",
          "Existe mais de um lançamento pendente. Responda "
              + acao
              + " <id> para escolher ou "
              + acao
              + " todos.");
    }
    return WhatsappConfirmacaoResultado.comEnvio("DUPLICADA", "Este lançamento já foi processado.");
  }

  private Optional<WhatsappConfirmacaoPendente> buscarPendencia(
      Long telefoneId, Long confirmacaoId, Long empresaId, Long usuarioId) {
    if (confirmacaoId != null) {
      Optional<WhatsappConfirmacaoPendente> pendencia =
          confirmacaoRepository.findById(confirmacaoId);
      if (pendencia.isEmpty()
          || !pendenciaPertenceAoUsuario(pendencia.get(), telefoneId, empresaId, usuarioId)
          || !"PENDENTE".equals(pendencia.get().getStatus())) {
        return Optional.empty();
      }
      return pendencia;
    }

    long pendentes =
        confirmacaoRepository.countByUsuarioTelefoneIdAndStatus(telefoneId, "PENDENTE");
    if (pendentes != 1) {
      return Optional.empty();
    }
    Optional<WhatsappConfirmacaoPendente> pendencia =
        confirmacaoRepository.findFirstByUsuarioTelefoneIdAndStatusOrderByCriadoEmDesc(
            telefoneId, "PENDENTE");
    if (pendencia.isPresent()
        && !pendenciaPertenceAoUsuario(pendencia.get(), telefoneId, empresaId, usuarioId)) {
      return Optional.empty();
    }
    return pendencia;
  }

  private boolean pendenciaPertenceAoUsuario(
      WhatsappConfirmacaoPendente pendencia, Long telefoneId, Long empresaId, Long usuarioId) {
    UsuarioTelefone telefone = pendencia.getUsuarioTelefone();
    return telefone != null
        && Objects.equals(telefoneId, telefone.getId())
        && telefone.getUsuario() != null
        && Objects.equals(usuarioId, telefone.getUsuario().getId())
        && telefone.getEmpresa() != null
        && Objects.equals(empresaId, telefone.getEmpresa().getId());
  }

  private boolean identidadeValida(UsuarioTelefone telefone) {
    return telefone.getUsuario() != null
        && telefone.getUsuario().isAtivo()
        && telefone.getUsuario().getEmpresa() != null
        && telefone.getEmpresa() != null
        && Objects.equals(
            telefone.getUsuario().getEmpresa().getId(), telefone.getEmpresa().getId());
  }

  private static Long paraLong(Object valor) {
    if (valor instanceof Number n) {
      return n.longValue();
    }
    if (valor instanceof String s && !s.isBlank()) {
      try {
        return Long.valueOf(s.trim());
      } catch (NumberFormatException e) {
        return null;
      }
    }
    return null;
  }

  private Map<String, Object> parseJson(String json) {
    try {
      return new tools.jackson.databind.ObjectMapper()
          .readValue(json, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }
}
