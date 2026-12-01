package com.controlefinanceiro.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
// O AiService mockado é o do motor legado (padrão até a fase 6). Por isso o motor fica fixado em
// ai.motor=legado (rollback AI_MOTOR=legado). Sem isso, o MotorSpringAi real atende e grava a
// memória do chat, que a limpeza deste teste não apaga.
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "ai.motor=legado")
class WhatsappConfirmacaoIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  private static final String NUMERO = "+5571999888777";
  private static final String OUTRO_NUMERO = "+5571888777666";
  private static final String NUMERO_NAO_VERIFICADO = "+5571777666555";

  /** {@code from} no formato real da Meta: só dígitos, sem "+". */
  private static final String FROM = "5571999888777";

  private static final String FROM_OUTRO = "5571888777666";
  private static final String FROM_NAO_VERIFICADO = "5571777666555";

  /** O mesmo celular de {@link #NUMERO}, como a Meta manda para números antigos: sem o 9. */
  private static final String FROM_SEM_NOVE = "557199888777";

  private static final String EMAIL = "whatsapp-fixture@controle.com";
  private static final String OUTRO_EMAIL = "whatsapp-outra-fixture@controle.com";
  private static final int ESPERA_ASSINCRONA_SEGUNDOS = 20;
  private static final long ESPERA_ASSINCRONA_MS = 20_000L;

  @Autowired private JdbcTemplate jdbc;
  @Autowired private UsuarioTelefoneRepository telefoneRepository;
  @Autowired private WhatsappConfirmacaoPendenteRepository confirmacaoRepository;
  @Autowired private WhatsappWebhookService webhookService;

  @MockitoBean private WhatsappEnvioService envioService;
  @MockitoBean private com.controlefinanceiro.ai.AiService aiService;

  @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
  private com.controlefinanceiro.lancamento.LancamentoService lancamentoService;

  private Long empresaId;
  private Long usuarioId;
  private Long categoriaId;
  private Long telefoneId;
  private Long empresaOutraId;
  private Long usuarioOutraId;
  private Long categoriaOutraId;
  private Long telefoneOutraId;
  private Long telefoneNaoVerificadoId;

  @BeforeEach
  void setup() {
    empresaId =
        jdbc.queryForObject(
            "INSERT INTO empresa (nome) VALUES (?) RETURNING id",
            Long.class,
            "Empresa WhatsApp Teste " + System.nanoTime());
    usuarioId =
        jdbc.queryForObject(
            "INSERT INTO usuario (empresa_id, email, senha_hash, nome, role, ativo) "
                + "VALUES (?, ?, ?, ?, 'USER', true) RETURNING id",
            Long.class,
            empresaId,
            EMAIL,
            "hash-fixture",
            "Usuario WhatsApp");
    categoriaId =
        jdbc.queryForObject(
            "INSERT INTO categoria (empresa_id, nome, tipo) VALUES (?, ?, 'SAIDA') RETURNING id",
            Long.class,
            empresaId,
            "Alimentacao");
    telefoneId =
        jdbc.queryForObject(
            "INSERT INTO usuario_telefone "
                + "(empresa_id, usuario_id, numero_e164, verificado_em, ativo) "
                + "VALUES (?, ?, ?, now(), true) RETURNING id",
            Long.class,
            empresaId,
            usuarioId,
            NUMERO);

    empresaOutraId =
        jdbc.queryForObject(
            "INSERT INTO empresa (nome) VALUES (?) RETURNING id",
            Long.class,
            "Empresa WhatsApp Outra " + System.nanoTime());
    usuarioOutraId =
        jdbc.queryForObject(
            "INSERT INTO usuario (empresa_id, email, senha_hash, nome, role, ativo) "
                + "VALUES (?, ?, ?, ?, 'USER', true) RETURNING id",
            Long.class,
            empresaOutraId,
            OUTRO_EMAIL,
            "hash-fixture",
            "Usuario Outra Empresa");
    categoriaOutraId =
        jdbc.queryForObject(
            "INSERT INTO categoria (empresa_id, nome, tipo) VALUES (?, ?, 'SAIDA') RETURNING id",
            Long.class,
            empresaOutraId,
            "Alimentacao");
    telefoneOutraId =
        jdbc.queryForObject(
            "INSERT INTO usuario_telefone "
                + "(empresa_id, usuario_id, numero_e164, verificado_em, ativo) "
                + "VALUES (?, ?, ?, now(), true) RETURNING id",
            Long.class,
            empresaOutraId,
            usuarioOutraId,
            OUTRO_NUMERO);
    telefoneNaoVerificadoId =
        jdbc.queryForObject(
            "INSERT INTO usuario_telefone (empresa_id, usuario_id, numero_e164, ativo) "
                + "VALUES (?, ?, ?, true) RETURNING id",
            Long.class,
            empresaId,
            usuarioId,
            NUMERO_NAO_VERIFICADO);
  }

  @AfterEach
  void limpar() {
    jdbc.update("DELETE FROM conta_a_pagar WHERE empresa_id IN (?, ?)", empresaId, empresaOutraId);
    jdbc.update("DELETE FROM lancamento WHERE empresa_id IN (?, ?)", empresaId, empresaOutraId);
    jdbc.update("DELETE FROM whatsapp_confirmacao_pendente");
    jdbc.update("DELETE FROM whatsapp_mensagem_processada");
    jdbc.update("DELETE FROM whatsapp_codigo_verificacao");
    jdbc.update("DELETE FROM auditoria_telefone");
    jdbc.update("DELETE FROM usuario_telefone");
    jdbc.update("DELETE FROM categoria WHERE empresa_id IN (?, ?)", empresaId, empresaOutraId);
    jdbc.update("DELETE FROM usuario WHERE email IN (?, ?)", EMAIL, OUTRO_EMAIL);
    jdbc.update("DELETE FROM empresa WHERE id IN (?, ?)", empresaId, empresaOutraId);
  }

  @Test
  void confirmacaoPorTextoSimGravaLancamentoComEmpresaEUsuarioDoTelefone() {
    Long pendenciaId = criarPendencia();
    org.mockito.ArgumentCaptor<com.controlefinanceiro.lancamento.LancamentoRequest> reqCaptor =
        org.mockito.ArgumentCaptor.forClass(
            com.controlefinanceiro.lancamento.LancamentoRequest.class);

    webhookService.processarConfirmacaoTexto("wamid-sim-1", FROM, "sim");

    assertThat(status(pendenciaId)).isEqualTo("CONFIRMADA");
    Integer lancamentos =
        jdbc.queryForObject(
            "SELECT count(*) FROM lancamento WHERE empresa_id = ? AND usuario_id = ? "
                + "AND message_id_origem = ? AND canal = 'WHATSAPP'",
            Integer.class,
            empresaId,
            usuarioId,
            "wamid-sim-1");
    assertThat(lancamentos).isEqualTo(1);
    verify(lancamentoService)
        .criarComCanal(
            eq(empresaId), eq(usuarioId), reqCaptor.capture(), eq("WHATSAPP"), eq("wamid-sim-1"));
    verify(envioService).enviarTexto(eq(FROM), contains("gravado"), eq("wamid-sim-1"));
    org.mockito.InOrder ordem = org.mockito.Mockito.inOrder(lancamentoService, envioService);
    ordem
        .verify(lancamentoService)
        .criarComCanal(
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any());
    ordem.verify(envioService).enviarTexto(eq(FROM), contains("gravado"), eq("wamid-sim-1"));
  }

  @Test
  void falhaAoCriarLancamentoNaoConfirmaPendenciaENaoEnviaSucesso() {
    Long pendenciaId = criarPendencia();
    org.mockito.Mockito.doThrow(new RuntimeException("falha simulada criarComCanal"))
        .when(lancamentoService)
        .criarComCanal(
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any());

    org.assertj.core.api.Assertions.assertThatCode(
            () ->
                webhookService.processarConfirmacaoTexto(
                    "wamid-falha-1", FROM, "sim " + pendenciaId))
        .doesNotThrowAnyException();

    assertThat(status(pendenciaId)).isEqualTo("PENDENTE");
    assertThat(contarLancamentos(empresaId)).isZero();
    assertThat(resultadoMensagem("wamid-falha-1")).isEqualTo("ERRO_CONFIRMAR");
    verify(envioService)
        .enviarTexto(
            eq(FROM), contains("Não foi possível processar sua confirmação"), eq("wamid-falha-1"));
    verify(envioService, org.mockito.Mockito.never())
        .enviarTexto(
            org.mockito.ArgumentMatchers.any(),
            contains("gravado"),
            org.mockito.ArgumentMatchers.any());
  }

  @Test
  void segundaConfirmacaoNaoGravaLancamentoDuplicado() {
    Long pendenciaId = criarPendencia();

    webhookService.processarConfirmacaoTexto("wamid-sim-2", FROM, "sim");
    webhookService.processarConfirmacaoTexto("wamid-sim-3", FROM, "sim");

    assertThat(status(pendenciaId)).isEqualTo("CONFIRMADA");
    Integer lancamentos =
        jdbc.queryForObject(
            "SELECT count(*) FROM lancamento WHERE empresa_id = ? AND message_id_origem LIKE 'wamid-sim-%'",
            Integer.class, empresaId);
    assertThat(lancamentos).isEqualTo(1);
  }

  @Test
  void pendenciaExpiradaNaoGravaLancamento() {
    Long pendenciaId = criarPendencia();
    jdbc.update(
        "UPDATE whatsapp_confirmacao_pendente SET expira_em = now() - interval '1 minute' WHERE id = ?",
        pendenciaId);

    webhookService.processarConfirmacaoTexto("wamid-sim-4", FROM, "sim");

    assertThat(status(pendenciaId)).isEqualTo("EXPIRADA");
    Integer lancamentos =
        jdbc.queryForObject(
            "SELECT count(*) FROM lancamento WHERE empresa_id = ?", Integer.class, empresaId);
    assertThat(lancamentos).isZero();
  }

  @Test
  void multiplasPendenciasSemIdPedeIdentificacao() {
    criarPendencia();
    Long segunda = criarPendencia();

    webhookService.processarConfirmacaoTexto("wamid-sim-5", FROM, "sim");

    assertThat(status(segunda)).isEqualTo("PENDENTE");
    Integer lancamentos =
        jdbc.queryForObject(
            "SELECT count(*) FROM lancamento WHERE empresa_id = ?", Integer.class, empresaId);
    assertThat(lancamentos).isZero();
    verify(envioService).enviarTexto(eq(FROM), contains("sim <id>"), eq("wamid-sim-5"));
  }

  @Test
  void confirmacaoComIdExplicativoConfirmaApenasAPendenciaIndicada() {
    criarPendencia();
    Long segunda = criarPendencia();

    webhookService.processarConfirmacaoTexto("wamid-sim-6", FROM, "sim " + segunda);

    assertThat(status(segunda)).isEqualTo("CONFIRMADA");
    Integer lancamentos =
        jdbc.queryForObject(
            "SELECT count(*) FROM lancamento WHERE empresa_id = ? AND message_id_origem = ?",
            Integer.class,
            empresaId,
            "wamid-sim-6");
    assertThat(lancamentos).isEqualTo(1);
  }

  @Test
  void cancelamentoPorTextoNaoGravaLancamento() {
    Long pendenciaId = criarPendencia();

    webhookService.processarConfirmacaoTexto("wamid-nao-1", FROM, "nao " + pendenciaId);

    assertThat(status(pendenciaId)).isEqualTo("CANCELADA");
    Integer lancamentos =
        jdbc.queryForObject(
            "SELECT count(*) FROM lancamento WHERE empresa_id = ?", Integer.class, empresaId);
    assertThat(lancamentos).isZero();
    verify(envioService).enviarTexto(eq(FROM), contains("cancelado"), eq("wamid-nao-1"));
  }

  @Test
  void mensagemSimDeNumeroNaoVerificadoNaoConfirmaPendencia() throws Exception {
    Long pendenciaId = criarPendencia(telefoneNaoVerificadoId);
    String messageId = "wamid-nao-verificado-1";

    webhookService.processarWebhook(payloadTexto(messageId, FROM_NAO_VERIFICADO, "sim"), "sig");

    aguardarResultado(messageId, "NAO_VERIFICADO");
    assertThat(status(pendenciaId)).isEqualTo("PENDENTE");
    assertThat(contarLancamentos(empresaId)).isZero();
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarInstrucaoCadastro(eq(FROM_NAO_VERIFICADO), eq(messageId));
  }

  @Test
  void duplicataConcorrenteComDoisWamidDiferentesGravaUmUnicoLancamento() throws Exception {
    for (int tentativa = 1; tentativa <= 5; tentativa++) {
      reset(envioService);
      Long pendenciaId = criarPendencia();
      String primeiro = "wamid-race-" + tentativa + "-a";
      String segundo = "wamid-race-" + tentativa + "-b";
      CyclicBarrier barreira = new CyclicBarrier(2);
      List<Throwable> erros = Collections.synchronizedList(new ArrayList<>());

      Thread primeiraThread = threadWebhook(primeiro, barreira, erros);
      Thread segundaThread = threadWebhook(segundo, barreira, erros);
      primeiraThread.start();
      segundaThread.start();
      primeiraThread.join();
      segundaThread.join();

      assertThat(erros).isEmpty();
      aguardarResultados(primeiro, segundo, erros);

      assertThat(status(pendenciaId)).isEqualTo("CONFIRMADA");
      Integer lancamentos =
          jdbc.queryForObject(
              "SELECT count(*) FROM lancamento WHERE empresa_id = ? AND message_id_origem IN (?, ?)",
              Integer.class,
              empresaId,
              primeiro,
              segundo);
      assertThat(lancamentos).isEqualTo(1);

      ArgumentCaptor<String> textos = ArgumentCaptor.forClass(String.class);
      verify(envioService, timeout(ESPERA_ASSINCRONA_MS).times(2))
          .enviarTexto(eq(FROM), textos.capture(), anyString());
      assertThat(textos.getAllValues())
          .filteredOn(texto -> texto.contains("já foi processado"))
          .hasSize(1);
      assertThat(textos.getAllValues()).filteredOn(texto -> texto.contains("gravado")).hasSize(1);
    }
  }

  @Test
  void mensagemTextoDeNumeroVerificadoRegistraEEnviaResposta() throws Exception {
    org.mockito.Mockito.when(
            aiService.processar(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()))
        .thenReturn(
            new com.controlefinanceiro.ai.AiResponse(
                "consulta",
                "Seu saldo atual é R$ 100,00",
                java.util.List.of(),
                null,
                java.util.List.of(),
                java.util.List.of()));

    String messageId = "wamid-texto-comum-1";
    webhookService.processarWebhook(payloadTexto(messageId, FROM, "qual meu saldo?"), "sig");

    aguardarResultado(messageId, "CONSULTA");
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarTexto(eq(FROM), contains("Saldo"), eq(messageId));
  }

  @Test
  void confirmacaoComTelefoneVerificadoDeOutraEmpresaNaoGravaNaEmpresaDaPendencia()
      throws Exception {
    Long pendenciaId = criarPendencia();
    String messageId = "wamid-cross-tenant-1";

    webhookService.processarWebhook(payloadTexto(messageId, FROM_OUTRO, "sim"), "sig");

    aguardarResultado(messageId, "DUPLICADA");
    assertThat(status(pendenciaId)).isEqualTo("PENDENTE");
    assertThat(contarLancamentos(empresaId)).isZero();
    assertThat(contarLancamentos(empresaOutraId)).isZero();
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarTexto(eq(FROM_OUTRO), contains("já foi processado"), eq(messageId));
  }

  private void iaPropoe(com.controlefinanceiro.ai.AiResponse.AiPropostaLancamento... propostas) {
    List<com.controlefinanceiro.ai.AiResponse.AiPropostaLancamento> lista = List.of(propostas);
    org.mockito.Mockito.when(
            aiService.processar(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()))
        .thenReturn(
            com.controlefinanceiro.ai.RespostasIa.montarRespostaLancamento(new ArrayList<>(lista)));
  }

  private void iaPropoeContas(com.controlefinanceiro.ai.AiResponse.AiPropostaConta... contas) {
    org.mockito.Mockito.when(
            aiService.processar(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()))
        .thenReturn(
            com.controlefinanceiro.ai.AiResponse.contasAPagar("Entendi a conta.", List.of(contas)));
  }

  private static com.controlefinanceiro.ai.AiResponse.AiPropostaConta conta(
      String descricao, String valor, String vencimento) {
    return new com.controlefinanceiro.ai.AiResponse.AiPropostaConta(
        descricao, new java.math.BigDecimal(valor), vencimento, "Alimentacao");
  }

  private int contarContas() {
    return jdbc.queryForObject(
        "SELECT count(*) FROM conta_a_pagar WHERE empresa_id = ? AND usuario_id = ?",
        Integer.class,
        empresaId,
        usuarioId);
  }

  @Test
  void contaPropostaViraPendenciaESimCriaAContaSemLancamento() throws Exception {
    iaPropoeContas(conta("Aluguel", "1500.00", "2026-12-10"));
    webhookService.processarWebhook(
        payloadTexto("wamid-conta-1", FROM, "aluguel 1500 vence dia 10"), "sig");
    aguardarResultado("wamid-conta-1", "CONFIRMACAO_PENDENTE");
    List<Long> ids = pendencias();
    assertThat(ids).hasSize(1);
    assertThat(resumoEnviado("wamid-conta-1"))
        .contains("conta a pagar")
        .contains("Aluguel")
        .contains("R$ 1.500,00")
        .contains("10/12/2026")
        .contains("sim " + ids.get(0));
    assertThat(contarContas()).isZero();

    webhookService.processarWebhook(
        payloadTexto("wamid-conta-sim", FROM, "sim " + ids.get(0)), "sig");

    aguardarResultado("wamid-conta-sim", "GRAVADA");
    assertThat(status(ids.get(0))).isEqualTo("CONFIRMADA");
    var conta =
        jdbc.queryForMap(
            "SELECT descricao, valor, vencimento, categoria_id, pago, origem FROM conta_a_pagar"
                + " WHERE empresa_id = ? AND usuario_id = ?",
            empresaId,
            usuarioId);
    assertThat(conta.get("descricao")).isEqualTo("Aluguel");
    assertThat((java.math.BigDecimal) conta.get("valor")).isEqualByComparingTo("1500.00");
    assertThat(conta.get("vencimento").toString()).isEqualTo("2026-12-10");
    assertThat(((Number) conta.get("categoria_id")).longValue()).isEqualTo(categoriaId);
    assertThat(conta.get("pago")).isEqualTo(false);
    // Conta a pagar não é lançamento: nada entra no extrato até a baixa.
    assertThat(contarLancamentos(empresaId)).isZero();
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarTexto(eq(FROM), contains("Conta a pagar criada"), eq("wamid-conta-sim"));

    // Segundo "sim" para a mesma pendência não cria outra conta.
    webhookService.processarWebhook(
        payloadTexto("wamid-conta-sim-2", FROM, "sim " + ids.get(0)), "sig");
    aguardarResultado("wamid-conta-sim-2", "REJEITADA");
    assertThat(contarContas()).isEqualTo(1);
  }

  @Test
  void simTodosCriaTodasAsContasDoLote() throws Exception {
    iaPropoeContas(conta("Luz", "180.50", "2026-12-05"), conta("Internet", "99.90", "2026-12-15"));
    webhookService.processarWebhook(payloadTexto("wamid-contas-2", FROM, "duas contas"), "sig");
    aguardarResultado("wamid-contas-2", "CONFIRMACAO_PENDENTE");
    assertThat(resumoEnviado("wamid-contas-2")).contains("2 contas a pagar").contains("sim todos");

    webhookService.processarWebhook(payloadTexto("wamid-contas-todos", FROM, "sim todos"), "sig");

    aguardarResultado("wamid-contas-todos", "GRAVADA");
    assertThat(contarContas()).isEqualTo(2);
    assertThat(contarLancamentos(empresaId)).isZero();
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarTexto(eq(FROM), contains("2 itens gravados"), eq("wamid-contas-todos"));
  }

  @Test
  void contaExpiradaNaoCriaContaEAvisaComTextoDeConta() throws Exception {
    iaPropoeContas(conta("Aluguel", "1500.00", "2026-12-10"));
    webhookService.processarWebhook(payloadTexto("wamid-conta-exp", FROM, "aluguel"), "sig");
    aguardarResultado("wamid-conta-exp", "CONFIRMACAO_PENDENTE");
    Long id = pendencias().get(0);
    jdbc.update(
        "UPDATE whatsapp_confirmacao_pendente SET expira_em = now() - interval '1 minute'"
            + " WHERE id = ?",
        id);

    webhookService.processarWebhook(payloadTexto("wamid-conta-exp-sim", FROM, "sim " + id), "sig");

    aguardarResultado("wamid-conta-exp-sim", "EXPIRADA");
    assertThat(contarContas()).isZero();
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarTexto(eq(FROM), contains("Esta conta a pagar expirou"), eq("wamid-conta-exp-sim"));
  }

  @Test
  void contaComVencimentoInexistenteRejeitaSemCriarPendencia() throws Exception {
    iaPropoeContas(conta("Aluguel", "1500.00", "2026-02-30"));
    webhookService.processarWebhook(payloadTexto("wamid-conta-data", FROM, "aluguel"), "sig");
    aguardarResultado("wamid-conta-data", "REJEITADA");
    assertThat(pendencias()).isEmpty();
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarTexto(eq(FROM), contains("vencimento"), eq("wamid-conta-data"));
  }

  @Test
  void contaComValorNaoPositivoRejeitaSemCriarPendencia() throws Exception {
    iaPropoeContas(conta("Aluguel", "0", "2026-12-10"));
    webhookService.processarWebhook(payloadTexto("wamid-conta-zero", FROM, "aluguel"), "sig");
    aguardarResultado("wamid-conta-zero", "REJEITADA");
    assertThat(pendencias()).isEmpty();
  }

  private static com.controlefinanceiro.ai.AiResponse.AiPropostaLancamento proposta(
      String valor, String categoria, String descricao) {
    return new com.controlefinanceiro.ai.AiResponse.AiPropostaLancamento(
        "SAIDA", new java.math.BigDecimal(valor), "2026-11-10", null, categoria, descricao);
  }

  private List<Long> pendencias() {
    return jdbc.queryForList(
        "SELECT id FROM whatsapp_confirmacao_pendente WHERE usuario_telefone_id = ? ORDER BY id",
        Long.class,
        telefoneId);
  }

  private String resumoEnviado(String messageId) {
    ArgumentCaptor<String> texto = ArgumentCaptor.forClass(String.class);
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarConfirmacao(eq(FROM), texto.capture(), anyString(), anyString(), eq(messageId));
    return texto.getValue();
  }

  @Test
  void duasPropostasNumaMensagemCriamDuasPendenciasEUmResumoComCadaId() throws Exception {
    iaPropoe(proposta("89.90", "Alimentacao", "Almoço"), proposta("34.90", "Alimentacao", "Café"));
    String messageId = "wamid-duas-1";

    webhookService.processarWebhook(
        payloadTexto(messageId, FROM, "almoço 89,90 e café 34,90"), "sig");

    aguardarResultado(messageId, "CONFIRMACAO_PENDENTE");
    List<Long> ids = pendencias();
    assertThat(ids).hasSize(2);
    String resumo = resumoEnviado(messageId);
    assertThat(resumo)
        .contains("sim " + ids.get(0))
        .contains("sim " + ids.get(1))
        .contains("sim todos")
        .contains("não todos")
        .contains("R$ 89,90")
        .contains("R$ 34,90")
        .contains("Alimentacao");
    // Categoria real já gravada na proposta da pendência.
    assertThat(
            jdbc.queryForList(
                "SELECT (proposta->>'categoriaId')::bigint FROM whatsapp_confirmacao_pendente"
                    + " WHERE usuario_telefone_id = ?",
                Long.class,
                telefoneId))
        .containsOnly(categoriaId);
  }

  @Test
  void simTodosGravaTodasAsPendencias() throws Exception {
    iaPropoe(proposta("89.90", "Alimentacao", "Almoço"), proposta("34.90", "Alimentacao", "Café"));
    webhookService.processarWebhook(payloadTexto("wamid-duas-2", FROM, "dois gastos"), "sig");
    aguardarResultado("wamid-duas-2", "CONFIRMACAO_PENDENTE");

    webhookService.processarWebhook(payloadTexto("wamid-sim-todos", FROM, "sim todos"), "sig");

    aguardarResultado("wamid-sim-todos", "GRAVADA");
    assertThat(pendencias()).allSatisfy(id -> assertThat(status(id)).isEqualTo("CONFIRMADA"));
    assertThat(contarLancamentos(empresaId)).isEqualTo(2);
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarTexto(eq(FROM), contains("2 lançamentos gravados"), eq("wamid-sim-todos"));
  }

  @Test
  void simTodosValeSoParaOUltimoResumoENaoParaPendenciasAntigas() throws Exception {
    Long antiga = criarPendencia(); // de uma mensagem anterior, ainda sem resposta
    iaPropoe(proposta("89.90", "Alimentacao", "Almoço"), proposta("34.90", "Alimentacao", "Café"));
    webhookService.processarWebhook(payloadTexto("wamid-lote-1", FROM, "dois gastos"), "sig");
    aguardarResultado("wamid-lote-1", "CONFIRMACAO_PENDENTE");

    webhookService.processarWebhook(payloadTexto("wamid-lote-sim", FROM, "sim todos"), "sig");

    aguardarResultado("wamid-lote-sim", "GRAVADA");
    assertThat(contarLancamentos(empresaId)).isEqualTo(2);
    assertThat(status(antiga)).isEqualTo("PENDENTE");
  }

  @Test
  void dataInvalidaDaIaRejeitaSemCriarPendencia() throws Exception {
    org.mockito.Mockito.when(
            aiService.processar(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()))
        .thenReturn(
            com.controlefinanceiro.ai.RespostasIa.montarRespostaLancamento(
                new ArrayList<>(
                    List.of(
                        proposta("10.00", "Alimentacao", "Ok"),
                        new com.controlefinanceiro.ai.AiResponse.AiPropostaLancamento(
                            "SAIDA",
                            new java.math.BigDecimal("50.00"),
                            "2026-02-29", // 2026 não é bissexto
                            null,
                            "Alimentacao",
                            "Mercado")))));
    String messageId = "wamid-data-invalida";

    webhookService.processarWebhook(payloadTexto(messageId, FROM, "gastei 50 dia 29/02"), "sig");

    aguardarResultado(messageId, "REJEITADA");
    assertThat(pendencias()).isEmpty();
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarTexto(eq(FROM), contains("data"), eq(messageId));
  }

  @Test
  void maisDeDezLancamentosNumaMensagemSaoRecusados() throws Exception {
    com.controlefinanceiro.ai.AiResponse.AiPropostaLancamento[] onze =
        new com.controlefinanceiro.ai.AiResponse.AiPropostaLancamento[11];
    for (int i = 0; i < onze.length; i++) {
      onze[i] = proposta((10 + i) + ".00", "Alimentacao", "Item " + i);
    }
    iaPropoe(onze);
    String messageId = "wamid-onze";

    webhookService.processarWebhook(payloadTexto(messageId, FROM, "lista grande"), "sig");

    aguardarResultado(messageId, "REJEITADA");
    assertThat(pendencias()).isEmpty();
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarTexto(eq(FROM), contains("no máximo 10"), eq(messageId));
  }

  @Test
  void naoTodosCancelaTodasAsPendencias() throws Exception {
    iaPropoe(proposta("89.90", "Alimentacao", "Almoço"), proposta("34.90", "Alimentacao", "Café"));
    webhookService.processarWebhook(payloadTexto("wamid-duas-3", FROM, "dois gastos"), "sig");
    aguardarResultado("wamid-duas-3", "CONFIRMACAO_PENDENTE");

    webhookService.processarWebhook(payloadTexto("wamid-nao-todos", FROM, "não todos"), "sig");

    aguardarResultado("wamid-nao-todos", "CANCELADA");
    assertThat(pendencias()).allSatisfy(id -> assertThat(status(id)).isEqualTo("CANCELADA"));
    assertThat(contarLancamentos(empresaId)).isZero();
  }

  @Test
  void categoriaSemCorrespondenciaUsaOutrosEAConfirmacaoGrava() throws Exception {
    iaPropoe(proposta("120.00", "Pet shop", "Ração"));
    String messageId = "wamid-sem-categoria-1";

    webhookService.processarWebhook(payloadTexto(messageId, FROM, "gastei 120 na ração"), "sig");

    aguardarResultado(messageId, "CONFIRMACAO_PENDENTE");
    Long outros =
        jdbc.queryForObject(
            "SELECT id FROM categoria WHERE empresa_id = ? AND nome = 'Outros' AND tipo = 'SAIDA'",
            Long.class,
            empresaId);
    assertThat(resumoEnviado(messageId)).contains("Outros").contains("Pet shop");

    webhookService.processarWebhook(payloadTexto("wamid-sim-outros", FROM, "sim"), "sig");

    aguardarResultado("wamid-sim-outros", "GRAVADA");
    assertThat(
            jdbc.queryForObject(
                "SELECT categoria_id FROM lancamento WHERE empresa_id = ?", Long.class, empresaId))
        .isEqualTo(outros);
  }

  @Test
  void mesmoMessageIdEmDuasEntregasConcorrentesChamaOMotorUmaVezSo() throws Exception {
    // A Meta reentrega o webhook; duas entregas da mesma mensagem ao mesmo tempo. O motor demora
    // (como a IA de verdade): sem reservar o message_id no início, as duas passavam.
    org.mockito.Mockito.when(
            aiService.processar(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()))
        .thenAnswer(
            inv -> {
              Thread.sleep(500);
              return new com.controlefinanceiro.ai.AiResponse(
                  "esclarecimento",
                  "Qual foi o valor?",
                  java.util.List.of(),
                  null,
                  java.util.List.of(),
                  java.util.List.of());
            });
    String messageId = "wamid-dup-concorrente-1";
    CyclicBarrier barreira = new CyclicBarrier(2);
    List<Throwable> erros = Collections.synchronizedList(new ArrayList<>());
    Runnable entrega =
        () -> {
          try {
            barreira.await();
            webhookService.processarWebhook(payloadTexto(messageId, FROM, "gastei"), "sig");
          } catch (Exception e) {
            erros.add(e);
          }
        };
    Thread a = new Thread(entrega);
    Thread b = new Thread(entrega);
    a.start();
    b.start();
    a.join();
    b.join();

    aguardarResultado(messageId, "ESCLARECIMENTO");
    Thread.sleep(1500); // tempo para uma segunda execução, se houvesse
    assertThat(erros).isEmpty();
    verify(aiService, org.mockito.Mockito.times(1))
        .processar(
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyString());
  }

  @Test
  void reservaOrfaEmProcessamentoHaMaisDeDezMinutosERetomada() throws Exception {
    // O processo morreu no meio: a linha ficou EM_PROCESSAMENTO. A reentrega da Meta retoma.
    jdbc.update(
        "INSERT INTO whatsapp_mensagem_processada (message_id, resultado, processada_em)"
            + " VALUES ('wamid-orfa', 'EM_PROCESSAMENTO', now() - interval '1 hour')");
    Long pendenciaId = criarPendencia();

    webhookService.processarWebhook(payloadTexto("wamid-orfa", FROM, "sim"), "sig");

    aguardarResultado("wamid-orfa", "GRAVADA");
    assertThat(status(pendenciaId)).isEqualTo("CONFIRMADA");
  }

  @Test
  void reservaRecenteEmProcessamentoNaoEProcessadaDeNovo() throws Exception {
    jdbc.update(
        "INSERT INTO whatsapp_mensagem_processada (message_id, resultado, processada_em)"
            + " VALUES ('wamid-em-curso', 'EM_PROCESSAMENTO', now())");
    Long pendenciaId = criarPendencia();

    webhookService.processarWebhook(payloadTexto("wamid-em-curso", FROM, "sim"), "sig");

    Thread.sleep(1500);
    assertThat(status(pendenciaId)).isEqualTo("PENDENTE");
    assertThat(resultadoMensagem("wamid-em-curso")).isEqualTo("EM_PROCESSAMENTO");
  }

  @Test
  void guardaOUserIdDoContatoDaMetaQuandoVemNoWebhook() throws Exception {
    org.mockito.Mockito.when(
            aiService.processar(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()))
        .thenReturn(
            new com.controlefinanceiro.ai.AiResponse(
                "esclarecimento",
                "Qual foi o valor?",
                java.util.List.of(),
                null,
                java.util.List.of(),
                java.util.List.of()));
    String messageId = "wamid-user-id-1";
    String payload =
        ("{\"entry\":[{\"changes\":[{\"value\":{\"contacts\":[{\"profile\":{\"name\":\"Maria\"},"
                + "\"wa_id\":\"%s\",\"user_id\":\"BR.1234567890\"}],"
                + "\"messages\":[{\"id\":\"%s\",\"from\":\"%s\",\"type\":\"text\","
                + "\"text\":{\"body\":\"gastei\"}}]}}]}]}")
            .formatted(FROM, messageId, FROM);

    webhookService.processarWebhook(payload, "sig");

    aguardarResultado(messageId, "ESCLARECIMENTO");
    assertThat(
            jdbc.queryForObject(
                "SELECT meta_user_id FROM usuario_telefone WHERE id = ?", String.class, telefoneId))
        .isEqualTo("BR.1234567890");
  }

  @Test
  void fromSemONoveReconheceTelefoneCadastradoComONove() throws Exception {
    Long pendenciaId = criarPendencia();
    String messageId = "wamid-sem-nove-1";

    webhookService.processarWebhook(payloadTexto(messageId, FROM_SEM_NOVE, "sim"), "sig");

    aguardarResultado(messageId, "GRAVADA");
    assertThat(status(pendenciaId)).isEqualTo("CONFIRMADA");
    assertThat(contarLancamentos(empresaId)).isEqualTo(1);
    // A resposta vai para o número que a Meta conhece (o from), não para o cadastrado.
    verify(envioService, timeout(ESPERA_ASSINCRONA_MS))
        .enviarTexto(eq(FROM_SEM_NOVE), contains("gravado"), eq(messageId));
  }

  @Test
  void fromComONoveReconheceTelefoneCadastradoSemONove() throws Exception {
    jdbc.update(
        "UPDATE usuario_telefone SET numero_e164 = ? WHERE id = ?", "+557199888777", telefoneId);
    Long pendenciaId = criarPendencia();
    String messageId = "wamid-com-nove-1";

    webhookService.processarWebhook(payloadTexto(messageId, FROM, "sim"), "sig");

    aguardarResultado(messageId, "GRAVADA");
    assertThat(status(pendenciaId)).isEqualTo("CONFIRMADA");
  }

  private Thread threadWebhook(String messageId, CyclicBarrier barreira, List<Throwable> erros) {
    return new Thread(
        () -> {
          try {
            barreira.await();
            webhookService.processarWebhook(payloadTexto(messageId, FROM, "sim"), "sig");
          } catch (Exception e) {
            erros.add(e);
          }
        });
  }

  private String payloadTexto(String messageId, String from, String texto) {
    return ("{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"entry-1\","
            + "\"changes\":[{\"value\":{\"messages\":[{\"id\":\"%s\",\"from\":\"%s\","
            + "\"text\":{\"body\":\"%s\"}}]}}]}]}")
        .formatted(messageId, from, texto);
  }

  private void aguardarResultado(String messageId, String resultadoEsperado)
      throws InterruptedException {
    long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(ESPERA_ASSINCRONA_SEGUNDOS);
    String ultimo = null;
    while (System.nanoTime() < limite) {
      ultimo =
          jdbc
              .query(
                  "SELECT resultado FROM whatsapp_mensagem_processada WHERE message_id = ?",
                  (rs, rowNum) -> rs.getString(1),
                  messageId)
              .stream()
              .findFirst()
              .orElse(null);
      if (resultadoEsperado.equals(ultimo)) {
        return;
      }
      Thread.sleep(20);
    }
    assertThat(ultimo).as("resultado da mensagem %s", messageId).isEqualTo(resultadoEsperado);
  }

  private void aguardarResultados(String primeiro, String segundo, List<Throwable> erros)
      throws InterruptedException {
    long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(ESPERA_ASSINCRONA_SEGUNDOS);
    while (System.nanoTime() < limite) {
      Integer processadas =
          jdbc.queryForObject(
              "SELECT count(*) FROM whatsapp_mensagem_processada WHERE message_id IN (?, ?)"
                  + " AND resultado <> 'EM_PROCESSAMENTO'",
              Integer.class,
              primeiro,
              segundo);
      if (processadas != null && processadas == 2) {
        return;
      }
      Thread.sleep(20);
    }
    Integer processadas =
        jdbc.queryForObject(
            "SELECT count(*) FROM whatsapp_mensagem_processada WHERE message_id IN (?, ?)"
                + " AND resultado <> 'EM_PROCESSAMENTO'",
            Integer.class,
            primeiro,
            segundo);
    List<String> resultados =
        jdbc.query(
            "SELECT message_id || '=' || resultado FROM whatsapp_mensagem_processada "
                + "WHERE message_id IN (?, ?)",
            (rs, rowNum) -> rs.getString(1),
            primeiro,
            segundo);
    assertThat(processadas)
        .as(
            "mensagens processadas %s e %s; resultados=%s; erros=%s",
            primeiro, segundo, resultados, erros)
        .isEqualTo(2);
  }

  private int contarLancamentos(Long idEmpresa) {
    Integer total =
        jdbc.queryForObject(
            "SELECT count(*) FROM lancamento WHERE empresa_id = ?", Integer.class, idEmpresa);
    return total == null ? 0 : total;
  }

  private Long criarPendencia() {
    return criarPendencia(telefoneId);
  }

  private Long criarPendencia(Long idTelefone) {
    WhatsappConfirmacaoPendente pendencia = new WhatsappConfirmacaoPendente();
    pendencia.setUsuarioTelefone(telefoneRepository.findById(idTelefone).orElseThrow());
    pendencia.setProposta(
        "{\"tipo\":\"SAIDA\",\"valor\":\"10.00\",\"data\":\"2026-11-19\","
            + "\"descricao\":\"teste\",\"categoriaSugerida\":\"Alimentacao\"}");
    pendencia.setExpiraEm(OffsetDateTime.now().plus(1, ChronoUnit.HOURS));
    pendencia.setStatus("PENDENTE");
    return confirmacaoRepository.saveAndFlush(pendencia).getId();
  }

  private String status(Long pendenciaId) {
    return jdbc.queryForObject(
        "SELECT status FROM whatsapp_confirmacao_pendente WHERE id = ?", String.class, pendenciaId);
  }

  private String resultadoMensagem(String messageId) {
    return jdbc.queryForObject(
        "SELECT resultado FROM whatsapp_mensagem_processada WHERE message_id = ?",
        String.class,
        messageId);
  }
}
