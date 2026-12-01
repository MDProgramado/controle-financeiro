package com.controlefinanceiro.whatsapp;

import com.controlefinanceiro.ai.AiRateLimiter;
import com.controlefinanceiro.ai.AiResponse;
import com.controlefinanceiro.ai.motor.MotorIa;
import com.controlefinanceiro.common.LimiteIaExcedidoException;
import com.controlefinanceiro.common.LogRedacao;
import com.controlefinanceiro.common.Relogio;
import com.controlefinanceiro.dashboard.DashboardService;
import com.controlefinanceiro.dashboard.dto.DashboardResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Núcleo do webhook do WhatsApp. Chama os mesmos services dos controllers REST (LancamentoService,
 * CategoriaService, DashboardService) — não há lógica de negócio nova.
 *
 * <p>Fluxo: valida assinatura → idempotência → busca telefone → interpreta com o motor de IA ativo
 * (MotorIa) → lançamento cria pendência + botões (não grava) → confirmação chama LancamentoService
 * → consulta chama DashboardService → registra message_id.
 */
@Service
public class WhatsappWebhookService {

  private static final Logger LOG = LoggerFactory.getLogger(WhatsappWebhookService.class);
  private static final int CONFIRMACAO_VALIDADE_HORAS = 24;

  private final UsuarioTelefoneRepository telefoneRepository;
  private final WhatsappMensagemProcessadaRepository mensagemRepository;
  private final WhatsappEnvioService envioService;

  /** Motor de IA ativo (ai.motor): legado ou spring-ai, mesmo contrato AiResponse. */
  private final MotorIa motor;

  private final CategoriaDaProposta categoriaDaProposta;
  private final DashboardService dashboardService;
  private final Relogio relogio;
  private final WhatsappConfirmacaoService confirmacaoService;

  /** Mesmo limite do chat web, por usuário: o WhatsApp não pode ser porta para gastar IA. */
  private final AiRateLimiter rateLimiter;

  /** Tipos de mensagem da Meta que o canal ainda não interpreta (só texto e botões). */
  private static final java.util.Set<String> TIPOS_NAO_SUPORTADOS =
      java.util.Set.of("audio", "image", "video", "document", "sticker", "location", "unsupported");

  /** "sim", "não", "sim 12", "não 12", "sim todos", "não todos" (com ou sem acento). */
  static final java.util.regex.Pattern CONFIRMACAO =
      java.util.regex.Pattern.compile(
          "^(sim|não|nao)(\\s+(\\d+|todos))?$",
          java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

  static final String TEXTO_TIPO_NAO_SUPORTADO =
      "Por enquanto eu entendo só mensagens de texto. Escreva, por exemplo: gastei 50 no mercado.";

  public WhatsappWebhookService(
      UsuarioTelefoneRepository telefoneRepository,
      WhatsappMensagemProcessadaRepository mensagemRepository,
      WhatsappEnvioService envioService,
      MotorIa motor,
      CategoriaDaProposta categoriaDaProposta,
      DashboardService dashboardService,
      WhatsappConfirmacaoService confirmacaoService,
      AiRateLimiter rateLimiter,
      Relogio relogio) {
    this.relogio = relogio;
    this.rateLimiter = rateLimiter;
    this.telefoneRepository = telefoneRepository;
    this.mensagemRepository = mensagemRepository;
    this.envioService = envioService;
    this.motor = motor;
    this.categoriaDaProposta = categoriaDaProposta;
    this.dashboardService = dashboardService;
    this.confirmacaoService = confirmacaoService;
  }

  /**
   * Processa webhook da Meta de forma assíncrona. A IA roda fora de transação; operações de banco
   * usam transações curtas nos métodos específicos.
   */
  @Async(WhatsappAsyncConfig.EXECUTOR_NAME)
  public void processarWebhook(String payload, String signature) {
    try {
      Map<String, Object> body = parseJson(payload);
      List<Map<String, Object>> entries = asMapList(body.get("entry"));
      if (entries == null) {
        LOG.warn("Webhook sem 'entry'");
        return;
      }

      for (Map<String, Object> entry : entries) {
        List<Map<String, Object>> changes = asMapList(entry.get("changes"));
        if (changes == null) continue;
        for (Map<String, Object> change : changes) {
          Map<String, Object> value = asStringMap(change.get("value"));
          if (value == null) continue;
          List<Map<String, Object>> messages = asMapList(value.get("messages"));
          if (messages == null) continue;
          Map<String, String> userIdPorWaId = userIdsDosContatos(value);
          for (Map<String, Object> message : messages) {
            processarMensagem(message, userIdPorWaId);
          }
        }
      }
    } catch (Exception e) {
      LOG.error("Erro ao processar webhook WhatsApp: {}", LogRedacao.mensagem(e));
    }
  }

  private List<Map<String, Object>> asMapList(Object value) {
    if (!(value instanceof List<?> list)) {
      return null;
    }

    List<Map<String, Object>> result = new java.util.ArrayList<>();
    for (Object item : list) {
      if (!(item instanceof Map<?, ?> map)) {
        return null;
      }

      Map<String, Object> typedMap = new java.util.HashMap<>();
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        if (!(entry.getKey() instanceof String key)) {
          return null;
        }
        typedMap.put(key, entry.getValue());
      }
      result.add(typedMap);
    }
    return result;
  }

  private Map<String, Object> asStringMap(Object value) {
    if (!(value instanceof Map<?, ?> map)) {
      return null;
    }

    Map<String, Object> result = new HashMap<>();
    for (Map.Entry<?, ?> entry : map.entrySet()) {
      if (!(entry.getKey() instanceof String key)) {
        return null;
      }
      result.put(key, entry.getValue());
    }
    return result;
  }

  /** contacts[]: wa_id → user_id (o user_id da Meta, quando vier). */
  private Map<String, String> userIdsDosContatos(Map<String, Object> value) {
    Map<String, String> porWaId = new HashMap<>();
    List<Map<String, Object>> contatos = asMapList(value.get("contacts"));
    if (contatos != null) {
      for (Map<String, Object> c : contatos) {
        if (c.get("wa_id") instanceof String waId
            && c.get("user_id") instanceof String userId
            && !userId.isBlank()) {
          porWaId.put(waId, userId.trim());
        }
      }
    }
    return porWaId;
  }

  private void processarMensagem(Map<String, Object> message, Map<String, String> userIdPorWaId) {
    String messageId = (String) message.get("id");
    // Idempotência: reserva o message_id ANTES de processar (INSERT ... ON CONFLICT DO NOTHING na
    // constraint UNIQUE). Outra entrega da mesma mensagem, mesmo concorrente, para aqui.
    if (messageId == null || mensagemRepository.reservar(messageId) == 0) {
      return;
    }
    try {
      processarMensagemReservada(messageId, message, userIdPorWaId);
    } catch (RuntimeException e) {
      LOG.error(
          "Erro ao processar mensagem WhatsApp: messageId={} erro={}",
          messageId,
          LogRedacao.mensagem(e));
      registrarMensagem(messageId, "ERRO");
      if (message.get("from") instanceof String from && !from.isBlank()) {
        envioService.enviarTexto(
            from,
            "Não consegui processar sua mensagem agora. Tente novamente em instantes.",
            messageId);
      }
    }
  }

  private void processarMensagemReservada(
      String messageId, Map<String, Object> message, Map<String, String> userIdPorWaId) {
    String from = message.get("from") instanceof String f ? f : null;
    if (from == null || from.isBlank()) {
      // Com username ativo a Meta pode mandar só o BSUID (from_user_id), sem o número. Ainda não
      // há vínculo por BSUID: registra e não responde (não há para onde).
      registrarMensagem(messageId, "SEM_REMETENTE");
      return;
    }
    Map<String, Object> text = asStringMap(message.get("text"));
    String corpo = text == null ? null : (String) text.get("body");
    Map<String, Object> button = asStringMap(message.get("button"));
    String payloadBtn = button == null ? null : (String) button.get("payload");

    Optional<UsuarioTelefone> telefoneOpt = telefoneRepository.buscarRemetente(from);
    if (telefoneOpt.isEmpty()) {
      envioService.enviarInstrucaoCadastro(from, messageId);
      registrarMensagem(messageId, "NAO_CADASTRADO");
      return;
    }

    UsuarioTelefone telefone = telefoneOpt.get();
    if (!telefone.isVerificado() || !telefone.isAtivo()) {
      envioService.enviarInstrucaoCadastro(from, messageId);
      registrarMensagem(messageId, "NAO_VERIFICADO");
      return;
    }
    if (!identidadeValida(telefone)) {
      rejeitarIdentidade(messageId, from);
      return;
    }

    Long empresaId = telefone.getEmpresa().getId();
    Long usuarioId = telefone.getUsuario().getId();

    String metaUserId = userIdPorWaId.get(from);
    if (metaUserId != null && !metaUserId.equals(telefone.getMetaUserId())) {
      telefoneRepository.atualizarMetaUserId(telefone.getId(), metaUserId);
    }

    if (button != null) {
      processarConfirmacaoBotao(messageId, from, payloadBtn, empresaId, usuarioId);
      return;
    }

    if (TIPOS_NAO_SUPORTADOS.contains(String.valueOf(message.get("type")))) {
      envioService.enviarTexto(from, TEXTO_TIPO_NAO_SUPORTADO, messageId);
      registrarMensagem(messageId, "TIPO_NAO_SUPORTADO");
      return;
    }

    if (corpo == null || corpo.isBlank()) {
      registrarMensagem(messageId, "REJEITADA");
      return;
    }

    String texto = corpo.trim();
    if (CONFIRMACAO.matcher(texto).matches()) {
      processarConfirmacaoTexto(messageId, from, texto, empresaId, usuarioId);
      return;
    }

    // Limite de IA por usuário (o mesmo do chat web), antes de chamar o motor. Confirmação
    // (sim/não) não passa por aqui: não usa IA.
    try {
      rateLimiter.verificar(usuarioId);
    } catch (LimiteIaExcedidoException e) {
      envioService.enviarTexto(from, e.getMessage(), messageId);
      registrarMensagem(messageId, "LIMITE_IA");
      return;
    }

    try {
      // Sessão por telefone (não pelo from): o mesmo celular com e sem o 9 é uma conversa só.
      AiResponse resposta =
          motor.responder(
              "whatsapp-" + telefone.getId(), empresaId.toString(), usuarioId.toString(), texto);

      switch (resposta.intent()) {
        case "lancamento" ->
            processarPropostaLancamento(messageId, from, telefone, empresaId, usuarioId, resposta);
        case AiResponse.INTENT_CONTA_A_PAGAR ->
            processarPropostaConta(messageId, from, telefone, empresaId, resposta);
        case "consulta" ->
            processarConsulta(messageId, from, telefone, empresaId, usuarioId, resposta);
        case "esclarecimento" -> processarEsclarecimento(messageId, from, resposta);
        default -> registrarMensagem(messageId, "REJEITADA");
      }
    } catch (RuntimeException e) {
      LOG.error(
          "Erro ao processar mensagem WhatsApp com IA: messageId={} erro={}",
          messageId,
          e.getClass().getSimpleName());
      envioService.enviarTexto(
          from,
          "Não consegui processar sua mensagem agora. Tente novamente em instantes.",
          messageId);
      registrarMensagem(messageId, "ERRO_IA");
    }
  }

  private void processarPropostaLancamento(
      String messageId,
      String from,
      UsuarioTelefone telefone,
      Long empresaId,
      Long usuarioId,
      AiResponse resposta) {
    List<AiResponse.AiPropostaLancamento> propostas =
        resposta.propostas() != null && !resposta.propostas().isEmpty()
            ? resposta.propostas()
            : (resposta.proposta() == null ? List.of() : List.of(resposta.proposta()));
    if (propostas.size() > MAXIMO_PROPOSTAS) {
      envioService.enviarTexto(
          from, "Mande no máximo " + MAXIMO_PROPOSTAS + " lançamentos por mensagem.", messageId);
      registrarMensagem(messageId, "REJEITADA");
      return;
    }
    if (propostas.isEmpty()) {
      envioService.enviarTexto(from, erroDeValor(null), messageId);
      registrarMensagem(messageId, "REJEITADA");
      return;
    }
    // Valida TODAS antes de gravar qualquer coisa (mesma regra do LancamentoService + data real).
    List<String> datas = new java.util.ArrayList<>();
    for (AiResponse.AiPropostaLancamento p : propostas) {
      String erro = erroDeValor(p);
      String data = erro == null ? dataDaProposta(p.data()) : null;
      if (erro == null && data == null) {
        erro =
            "Não entendi a data \""
                + p.data()
                + "\". Envie de novo com a data no formato dd/mm/aaaa.";
      }
      if (erro != null) {
        envioService.enviarTexto(from, erro, messageId);
        registrarMensagem(messageId, "REJEITADA");
        return;
      }
      datas.add(data);
    }

    // Uma pendência POR proposta, com a categoria real já resolvida (NÃO grava lançamento ainda).
    // Todas numa transação: falha numa não deixa as outras órfãs. O lote (messageId) restringe o
    // "sim todos" a ESTE resumo.
    List<Map<String, Object>> dadosDasPendencias = new java.util.ArrayList<>();
    List<CategoriaDaProposta.Resolvida> categorias = new java.util.ArrayList<>();
    for (int i = 0; i < propostas.size(); i++) {
      AiResponse.AiPropostaLancamento p = propostas.get(i);
      CategoriaDaProposta.Resolvida categoria =
          categoriaDaProposta.resolver(empresaId, p.categoriaSugerida(), p.tipo());
      categorias.add(categoria);
      Map<String, Object> dados = new java.util.LinkedHashMap<>();
      dados.put("tipo", p.tipo());
      dados.put("valor", p.valor().toPlainString());
      dados.put("data", datas.get(i));
      dados.put("categoriaId", categoria.id());
      dados.put("categoriaNome", categoria.nome());
      dados.put("categoriaSugerida", p.categoriaSugerida());
      dados.put("descricao", p.descricao());
      dados.put(WhatsappConfirmacaoService.LOTE, messageId);
      dadosDasPendencias.add(dados);
    }
    List<Long> ids =
        confirmacaoService.criarPendencias(
            telefone,
            dadosDasPendencias.stream().map(this::toJson).toList(),
            relogio.agora().plus(CONFIRMACAO_VALIDADE_HORAS, ChronoUnit.HOURS));
    List<ItemResumo> itens = new java.util.ArrayList<>();
    for (int i = 0; i < propostas.size(); i++) {
      itens.add(new ItemResumo(ids.get(i), propostas.get(i), datas.get(i), categorias.get(i)));
    }

    Long primeira = itens.get(0).pendenciaId();
    envioService.enviarConfirmacao(
        from,
        resumoDasPropostas(itens),
        "CONFIRMAR_" + primeira,
        "CANCELAR_" + primeira,
        messageId);
    registrarMensagem(messageId, "CONFIRMACAO_PENDENTE");
  }

  /**
   * Contas a pagar propostas pela IA: mesma mecânica dos lançamentos (pendência por conta, "sim N",
   * "sim todos" do lote, 24h de validade), mas o "sim" cria a conta a pagar. Valida todas antes de
   * criar qualquer pendência.
   */
  private void processarPropostaConta(
      String messageId,
      String from,
      UsuarioTelefone telefone,
      Long empresaId,
      AiResponse resposta) {
    List<AiResponse.AiPropostaConta> contas =
        resposta.contasPropostas() == null ? List.of() : resposta.contasPropostas();
    if (contas.size() > MAXIMO_PROPOSTAS) {
      envioService.enviarTexto(
          from, "Mande no máximo " + MAXIMO_PROPOSTAS + " contas por mensagem.", messageId);
      registrarMensagem(messageId, "REJEITADA");
      return;
    }
    if (contas.isEmpty()) {
      envioService.enviarTexto(from, erroDaConta(null), messageId);
      registrarMensagem(messageId, "REJEITADA");
      return;
    }
    List<LocalDate> vencimentos = new java.util.ArrayList<>();
    for (AiResponse.AiPropostaConta c : contas) {
      String erro = erroDaConta(c);
      LocalDate vencimento = erro == null ? dataReal(c.vencimento()) : null;
      if (erro == null && vencimento == null) {
        erro =
            "Não entendi o vencimento \""
                + c.vencimento()
                + "\". Envie de novo com a data no formato dd/mm/aaaa.";
      }
      if (erro != null) {
        envioService.enviarTexto(from, erro, messageId);
        registrarMensagem(messageId, "REJEITADA");
        return;
      }
      vencimentos.add(vencimento);
    }

    List<Map<String, Object>> dadosDasPendencias = new java.util.ArrayList<>();
    List<CategoriaDaProposta.Resolvida> categorias = new java.util.ArrayList<>();
    for (int i = 0; i < contas.size(); i++) {
      AiResponse.AiPropostaConta c = contas.get(i);
      CategoriaDaProposta.Resolvida categoria =
          categoriaDaProposta.resolver(empresaId, c.categoriaSugerida(), "SAIDA");
      categorias.add(categoria);
      Map<String, Object> dados = new java.util.LinkedHashMap<>();
      dados.put(WhatsappConfirmacaoService.PENDENCIA, WhatsappConfirmacaoService.PENDENCIA_CONTA);
      dados.put("descricao", c.descricao().trim());
      dados.put("valor", c.valor().toPlainString());
      dados.put("vencimento", vencimentos.get(i).toString());
      dados.put("categoriaId", categoria.id());
      dados.put("categoriaNome", categoria.nome());
      dados.put("categoriaSugerida", c.categoriaSugerida());
      dados.put(WhatsappConfirmacaoService.LOTE, messageId);
      dadosDasPendencias.add(dados);
    }
    List<Long> ids =
        confirmacaoService.criarPendencias(
            telefone,
            dadosDasPendencias.stream().map(this::toJson).toList(),
            relogio.agora().plus(CONFIRMACAO_VALIDADE_HORAS, ChronoUnit.HOURS));

    Long primeira = ids.get(0);
    envioService.enviarConfirmacao(
        from,
        resumoDasContas(ids, contas, vencimentos, categorias),
        "CONFIRMAR_" + primeira,
        "CANCELAR_" + primeira,
        messageId);
    registrarMensagem(messageId, "CONFIRMACAO_PENDENTE");
  }

  /** Descrição presente (até 200), valor positivo com até 2 casas e 12 dígitos inteiros. */
  private static String erroDaConta(AiResponse.AiPropostaConta c) {
    if (c == null || c.descricao() == null || c.descricao().isBlank()) {
      return "Não entendi a conta. Envie a descrição, o valor e o vencimento.";
    }
    if (c.descricao().trim().length() > 200) {
      return "A descrição da conta deve ter no máximo 200 caracteres.";
    }
    if (c.valor() == null || c.valor().signum() <= 0) {
      return "Valor deve ser positivo. Envie novamente.";
    }
    if (c.valor().scale() > 2 || c.valor().precision() - c.valor().scale() > 12) {
      return "Valor inválido. Envie novamente com no máximo 2 casas decimais.";
    }
    return null;
  }

  /** Data de calendário real (a IA pode devolver "2026-02-29"); inválida ou ausente → null. */
  private static LocalDate dataReal(String data) {
    if (data == null || data.isBlank()) {
      return null;
    }
    try {
      return LocalDate.parse(data.trim());
    } catch (java.time.format.DateTimeParseException e) {
      return null;
    }
  }

  /** Resumo das contas propostas, no mesmo formato de confirmação dos lançamentos. */
  static String resumoDasContas(
      List<Long> ids,
      List<AiResponse.AiPropostaConta> contas,
      List<LocalDate> vencimentos,
      List<CategoriaDaProposta.Resolvida> categorias) {
    List<String> linhas = new java.util.ArrayList<>();
    for (int i = 0; i < contas.size(); i++) {
      AiResponse.AiPropostaConta c = contas.get(i);
      linhas.add(
          c.descricao().trim()
              + " de "
              + com.controlefinanceiro.ai.RespostasIa.formatarMoeda(c.valor())
              + ", vence em "
              + vencimentos.get(i).format(DATA_BR)
              + " — "
              + categorias.get(i).nome());
    }
    StringBuilder sb = new StringBuilder();
    if (contas.size() == 1) {
      sb.append("Entendi esta conta a pagar: ").append(linhas.get(0)).append(".\n");
      sb.append("Responda sim ")
          .append(ids.get(0))
          .append(" para criar ou não ")
          .append(ids.get(0))
          .append(" para cancelar.");
      return sb.toString();
    }
    sb.append("Entendi ").append(contas.size()).append(" contas a pagar:\n");
    for (int i = 0; i < contas.size(); i++) {
      sb.append(ids.get(i)).append(") ").append(linhas.get(i)).append('\n');
    }
    sb.append("Para criar: ");
    ids.forEach(id -> sb.append("sim ").append(id).append(", "));
    sb.append("ou sim todos.\nPara cancelar: ");
    ids.forEach(id -> sb.append("não ").append(id).append(", "));
    sb.append("ou não todos.");
    return sb.toString();
  }

  /** Uma linha do resumo de propostas. */
  private record ItemResumo(
      Long pendenciaId,
      AiResponse.AiPropostaLancamento proposta,
      String data,
      CategoriaDaProposta.Resolvida categoria) {}

  /** Lançamentos por mensagem: o resumo precisa caber na tela e no "sim todos". */
  static final int MAXIMO_PROPOSTAS = 10;

  private static final java.time.format.DateTimeFormatter DATA_BR =
      java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");

  /**
   * Data da proposta: sem data, hoje em São Paulo; com data, só se for uma data de calendário real
   * (a IA pode devolver "2026-02-29"). Inválida → null.
   */
  private String dataDaProposta(String data) {
    if (data == null || data.isBlank()) {
      return relogio.hoje().toString();
    }
    try {
      return LocalDate.parse(data.trim()).toString();
    } catch (java.time.format.DateTimeParseException e) {
      return null;
    }
  }

  /** Mesma regra de valor do LancamentoService: presente, positivo e no máximo 2 casas. */
  private static String erroDeValor(AiResponse.AiPropostaLancamento p) {
    if (p == null
        || p.valor() == null
        || !("ENTRADA".equals(p.tipo()) || "SAIDA".equals(p.tipo()))) {
      return "Valor inválido ou zero. Envie novamente com um valor válido.";
    }
    if (p.valor().signum() <= 0) {
      return "Valor deve ser positivo. Envie novamente.";
    }
    if (p.valor().scale() > 2) {
      return "Valor deve ter no máximo 2 casas decimais. Envie novamente.";
    }
    return null;
  }

  /**
   * Resumo único das propostas, cada uma com o seu id para confirmar ("sim 12") e, com mais de uma,
   * "sim todos" / "não todos". A categoria mostrada é a REAL que vai ser gravada; sem
   * correspondência, avisa que usou a "Outros" do tipo.
   */
  static String resumoDasPropostas(List<ItemResumo> itens) {
    StringBuilder sb = new StringBuilder();
    if (itens.size() == 1) {
      ItemResumo i = itens.get(0);
      sb.append("Entendi este lançamento: ").append(linhaDoResumo(i)).append(".\n");
      avisoDeCategoria(sb, i);
      sb.append("Responda sim ")
          .append(i.pendenciaId())
          .append(" para gravar ou não ")
          .append(i.pendenciaId())
          .append(" para cancelar.");
      return sb.toString();
    }
    sb.append("Entendi ").append(itens.size()).append(" lançamentos:\n");
    for (ItemResumo i : itens) {
      sb.append(i.pendenciaId()).append(") ").append(linhaDoResumo(i)).append('\n');
    }
    for (ItemResumo i : itens) {
      avisoDeCategoria(sb, i);
    }
    sb.append("Para gravar: ");
    itens.forEach(i -> sb.append("sim ").append(i.pendenciaId()).append(", "));
    sb.append("ou sim todos.\nPara cancelar: ");
    itens.forEach(i -> sb.append("não ").append(i.pendenciaId()).append(", "));
    sb.append("ou não todos.");
    return sb.toString();
  }

  private static String linhaDoResumo(ItemResumo i) {
    AiResponse.AiPropostaLancamento p = i.proposta();
    String linha =
        ("ENTRADA".equals(p.tipo()) ? "Entrada" : "Saída")
            + " de "
            + com.controlefinanceiro.ai.RespostasIa.formatarMoeda(p.valor())
            + " em "
            + LocalDate.parse(i.data())
                .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
            + " — "
            + i.categoria().nome();
    return p.descricao() == null || p.descricao().isBlank()
        ? linha
        : linha + " (" + p.descricao().trim() + ")";
  }

  private static void avisoDeCategoria(StringBuilder sb, ItemResumo i) {
    String sugerida = i.proposta().categoriaSugerida();
    if (i.categoria().semCorrespondencia() && sugerida != null && !sugerida.isBlank()) {
      sb.append("Não encontrei a categoria \"")
          .append(sugerida.trim())
          .append("\"; usei ")
          .append(i.categoria().nome())
          .append(". Você pode mudar depois no app.\n");
    }
  }

  private void processarConfirmacaoBotao(
      String messageId, String from, String payloadBtn, Long empresaId, Long usuarioId) {
    if (payloadBtn == null) {
      registrarMensagem(messageId, "REJEITADA");
      return;
    }
    try {
      if (payloadBtn.startsWith("CONFIRMAR_")) {
        Long confirmacaoId = Long.parseLong(payloadBtn.substring("CONFIRMAR_".length()));
        confirmarLancamento(messageId, from, confirmacaoId, empresaId, usuarioId);
      } else if (payloadBtn.startsWith("CANCELAR_")) {
        Long confirmacaoId = Long.parseLong(payloadBtn.substring("CANCELAR_".length()));
        cancelarLancamento(messageId, from, confirmacaoId, empresaId, usuarioId);
      } else {
        registrarMensagem(messageId, "REJEITADA");
      }
    } catch (NumberFormatException e) {
      registrarMensagem(messageId, "REJEITADA");
    }
  }

  void processarConfirmacaoTexto(String messageId, String from, String texto) {
    UsuarioTelefone telefone = telefoneRepository.buscarRemetente(from).orElse(null);
    if (telefone == null) {
      registrarMensagem(messageId, "REJEITADA");
      return;
    }
    processarConfirmacaoTexto(
        messageId, from, texto, telefone.getEmpresa().getId(), telefone.getUsuario().getId());
  }

  void processarConfirmacaoTexto(
      String messageId, String from, String texto, Long empresaId, Long usuarioId) {
    WhatsappConfirmacaoResultado resultado;
    try {
      resultado =
          confirmacaoService.processarConfirmacaoTexto(
              messageId, from, texto, empresaId, usuarioId);
    } catch (RuntimeException e) {
      LOG.error("Erro ao processar confirmacao WhatsApp: {}", LogRedacao.mensagem(e));
      envioService.enviarTexto(
          from, "Não foi possível processar sua confirmação agora. Tente novamente.", messageId);
      registrarMensagem(messageId, "ERRO_CONFIRMAR");
      return;
    }
    aplicarResultadoConfirmacao(messageId, from, resultado);
  }

  void confirmarLancamento(String messageId, String from, Long confirmacaoId) {
    UsuarioTelefone telefone = telefoneRepository.buscarRemetente(from).orElse(null);
    if (telefone == null) {
      registrarMensagem(messageId, "REJEITADA");
      return;
    }
    confirmarLancamento(
        messageId,
        from,
        confirmacaoId,
        telefone.getEmpresa().getId(),
        telefone.getUsuario().getId());
  }

  void confirmarLancamento(
      String messageId, String from, Long confirmacaoId, Long empresaId, Long usuarioId) {
    WhatsappConfirmacaoResultado resultado;
    try {
      resultado =
          confirmacaoService.confirmarLancamento(
              messageId, from, confirmacaoId, empresaId, usuarioId);
    } catch (RuntimeException e) {
      LOG.error("Erro ao confirmar lancamento WhatsApp: {}", LogRedacao.mensagem(e));
      envioService.enviarTexto(
          from, "Não foi possível confirmar o lançamento agora. Tente novamente.", messageId);
      registrarMensagem(messageId, "ERRO_CONFIRMAR");
      return;
    }
    aplicarResultadoConfirmacao(messageId, from, resultado);
  }

  void cancelarLancamento(String messageId, String from, Long confirmacaoId) {
    UsuarioTelefone telefone = telefoneRepository.buscarRemetente(from).orElse(null);
    if (telefone == null) {
      registrarMensagem(messageId, "REJEITADA");
      return;
    }
    cancelarLancamento(
        messageId,
        from,
        confirmacaoId,
        telefone.getEmpresa().getId(),
        telefone.getUsuario().getId());
  }

  void cancelarLancamento(
      String messageId, String from, Long confirmacaoId, Long empresaId, Long usuarioId) {
    WhatsappConfirmacaoResultado resultado;
    try {
      resultado =
          confirmacaoService.cancelarLancamento(
              messageId, from, confirmacaoId, empresaId, usuarioId);
    } catch (RuntimeException e) {
      LOG.error("Erro ao cancelar lancamento WhatsApp: {}", LogRedacao.mensagem(e));
      envioService.enviarTexto(
          from, "Não foi possível cancelar o lançamento agora. Tente novamente.", messageId);
      registrarMensagem(messageId, "ERRO_CANCELAR");
      return;
    }
    aplicarResultadoConfirmacao(messageId, from, resultado);
  }

  private void aplicarResultadoConfirmacao(
      String messageId, String from, WhatsappConfirmacaoResultado resultado) {
    if (resultado == null) {
      registrarMensagem(messageId, "REJEITADA");
      return;
    }
    if (resultado.enviarTexto() && resultado.textoEnvio() != null) {
      envioService.enviarTexto(from, resultado.textoEnvio(), messageId);
    }
    registrarMensagem(messageId, resultado.resultadoMensagem());
  }

  private boolean identidadeValida(UsuarioTelefone telefone) {
    return telefone.getUsuario() != null
        && telefone.getUsuario().isAtivo()
        && telefone.getUsuario().getEmpresa() != null
        && telefone.getEmpresa() != null
        && Objects.equals(
            telefone.getUsuario().getEmpresa().getId(), telefone.getEmpresa().getId());
  }

  private void rejeitarIdentidade(String messageId, String from) {
    envioService.enviarTexto(
        from, "Este número não está autorizado para esta empresa/usuário.", messageId);
    registrarMensagem(messageId, "REJEITADA");
  }

  private void processarConsulta(
      String messageId,
      String from,
      UsuarioTelefone telefone,
      Long empresaId,
      Long usuarioId,
      AiResponse resposta) {
    String consultaTexto = resposta.resposta();
    LocalDate mesRef = extrairMesReferencia(consultaTexto);

    DashboardResponse dashboard =
        dashboardService.obterDashboard(
            empresaId, usuarioId, mesRef.getYear(), mesRef.getMonthValue());

    String texto =
        String.format(
            "Resumo %02d/%d:\nEntradas: %s\nSaídas: %s\nSaldo: %s",
            mesRef.getMonthValue(),
            mesRef.getYear(),
            formatarMoeda(dashboard.totalEntradas()),
            formatarMoeda(dashboard.totalSaidas()),
            formatarMoeda(dashboard.saldo()));

    envioService.enviarTexto(from, texto, messageId);
    registrarMensagem(messageId, "CONSULTA");
  }

  private void processarEsclarecimento(String messageId, String from, AiResponse resposta) {
    envioService.enviarTexto(from, resposta.resposta(), messageId);
    registrarMensagem(messageId, "ESCLARECIMENTO");
  }

  private LocalDate extrairMesReferencia(String texto) {
    // Simplificado: o mês corrente de São Paulo. Extrair "janeiro/2026" etc. fica para depois.
    return relogio.hoje();
  }

  private String formatarMoeda(BigDecimal valor) {
    if (valor == null) {
      return "R$ 0,00";
    }
    java.text.DecimalFormat formato =
        new java.text.DecimalFormat(
            "#,##0.00",
            java.text.DecimalFormatSymbols.getInstance(java.util.Locale.forLanguageTag("pt-BR")));
    return "R$ " + formato.format(valor.setScale(2, java.math.RoundingMode.HALF_EVEN));
  }

  /** Resultado final da mensagem (atualiza a reserva EM_PROCESSAMENTO ou cria a linha). */
  private void registrarMensagem(String messageId, String resultado) {
    if (messageId != null) {
      mensagemRepository.registrarResultado(messageId, resultado);
    }
  }

  private Map<String, Object> parseJson(String json) {
    try {
      return new tools.jackson.databind.ObjectMapper()
          .readValue(json, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private String toJson(Map<String, Object> map) {
    try {
      return new tools.jackson.databind.ObjectMapper().writeValueAsString(map);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }
}
