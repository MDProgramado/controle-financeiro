package com.controlefinanceiro.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.common.OperacaoConflitanteException;
import com.controlefinanceiro.conta.ContaAPagarRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** CP-5: lembrete de vencimento pelo WhatsApp (opt-in, template, 1 por usuário por dia). */
@Testcontainers
@org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "whatsapp.template-lembrete=lembrete_contas",
      "contas.lembrete.na-inicializacao=false",
      "contas.lembrete.dias-antes=3",
      "contas.lembrete.dias-vencidas=30",
      "contas.recorrentes.na-inicializacao=false"
    })
class LembreteVencimentoIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  private static final LocalDate HOJE = LocalDate.of(2031, 3, 10);
  private static final String NUMERO = "+5571999111222";
  private static final String NUMERO_OUTRO = "+5571999333444";

  @Autowired private LembreteVencimentoService service;
  @Autowired private UsuarioTelefoneService telefoneService;
  @Autowired private UsuarioTelefoneRepository telefoneRepository;
  @Autowired private ContaAPagarRepository contaRepository;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private TransactionTemplate transacao;

  @Autowired private org.springframework.boot.resttestclient.TestRestTemplate rest;

  @MockitoBean private WhatsappEnvioService envioService;

  private static final WhatsappEnvioService.ResultadoEnvio ACEITO =
      WhatsappEnvioService.ResultadoEnvio.ACEITO;

  private Long empresaId;
  private Long usuarioId;
  private Long telefoneId;
  private Long categoriaId;
  private Long outroUsuarioId;
  private Long outroTelefoneId;

  @BeforeEach
  void preparar() {
    when(envioService.isConfigurado()).thenReturn(true);
    when(envioService.enviarTemplate(anyString(), anyString(), anyList())).thenReturn(ACEITO);
    empresaId =
        jdbc.queryForObject(
            "INSERT INTO empresa (nome) VALUES (?) RETURNING id",
            Long.class,
            "Empresa Lembrete " + System.nanoTime());
    usuarioId = usuario("lembrete-fixture@controle.com");
    outroUsuarioId = usuario("lembrete-outro-fixture@controle.com");
    categoriaId =
        jdbc.queryForObject(
            "INSERT INTO categoria (empresa_id, nome, tipo) VALUES (?, 'Moradia', 'SAIDA')"
                + " RETURNING id",
            Long.class,
            empresaId);
    telefoneId = telefone(usuarioId, NUMERO, true);
    outroTelefoneId = telefone(outroUsuarioId, NUMERO_OUTRO, false);

    conta(usuarioId, "Aluguel", "1500.00", HOJE.plusDays(2), false);
    conta(usuarioId, "Internet", "99.90", HOJE.plusDays(3), false);
    conta(usuarioId, "IPTU", "400.00", HOJE.plusDays(4), false); // fora da janela de 3 dias
    conta(usuarioId, "Luz", "180.50", HOJE.minusDays(1), false); // vencida recente: entra
    conta(usuarioId, "Esquecida", "50.00", HOJE.minusDays(31), false); // vencida há > 30 dias: não
    conta(usuarioId, "Condomínio", "600.00", HOJE, true); // paga
    conta(outroUsuarioId, "Do outro", "999.00", HOJE.plusDays(1), false);
  }

  @AfterEach
  void limpar() {
    jdbc.update("DELETE FROM whatsapp_lembrete_enviado WHERE empresa_id = ?", empresaId);
    jdbc.update("DELETE FROM conta_a_pagar WHERE empresa_id = ?", empresaId);
    jdbc.update("DELETE FROM fatura_cartao WHERE empresa_id = ?", empresaId);
    jdbc.update("DELETE FROM importacao_documento WHERE empresa_id = ?", empresaId);
    jdbc.update("DELETE FROM usuario_telefone WHERE empresa_id = ?", empresaId);
    jdbc.update("DELETE FROM categoria WHERE empresa_id = ?", empresaId);
    jdbc.update("DELETE FROM usuario WHERE empresa_id = ?", empresaId);
    jdbc.update("DELETE FROM empresa WHERE id = ?", empresaId);
  }

  @Test
  @DisplayName("envia 1 lembrete com quantidade, total e dias; 2ª execução no mesmo dia não envia")
  void umPorUsuarioPorDia() {
    LembreteVencimentoService.Execucao primeira = service.enviar(HOJE);
    LembreteVencimentoService.Execucao segunda = service.enviar(HOJE);

    assertThat(primeira.enviados()).isEqualTo(1);
    assertThat(segunda.enviados()).isZero();
    assertThat(segunda.jaEnviadosHoje()).isEqualTo(1);
    verify(envioService, times(1))
        .enviarTemplate(NUMERO, "lembrete_contas", List.of("3", "R$ 1.780,40", "13/03/2031"));
    // O outro usuário não ligou o lembrete.
    verify(envioService, never()).enviarTemplate(eq(NUMERO_OUTRO), anyString(), anyList());
    assertThat(reservas()).isEqualTo(1);

    // No dia seguinte pode enviar de novo.
    assertThat(service.enviar(HOJE.plusDays(1)).enviados()).isEqualTo(1);
  }

  @Test
  @DisplayName("Meta recusou (4xx): a reserva do dia é apagada e uma nova execução tenta de novo")
  void recusaLiberaReserva() {
    when(envioService.enviarTemplate(anyString(), anyString(), anyList()))
        .thenReturn(WhatsappEnvioService.ResultadoEnvio.RECUSADO);

    assertThat(service.enviar(HOJE).falhas()).isEqualTo(1);
    assertThat(reservas()).isZero();

    when(envioService.enviarTemplate(anyString(), anyString(), anyList())).thenReturn(ACEITO);
    assertThat(service.enviar(HOJE).enviados()).isEqualTo(1);
  }

  @Test
  @DisplayName("timeout/5xx (incerto): a reserva fica, para não mandar o lembrete duas vezes")
  void incertoMantemReserva() {
    when(envioService.enviarTemplate(anyString(), anyString(), anyList()))
        .thenReturn(WhatsappEnvioService.ResultadoEnvio.INCERTO);

    assertThat(service.enviar(HOJE).falhas()).isEqualTo(1);
    assertThat(reservas()).isEqualTo(1);
    assertThat(service.enviar(HOJE).jaEnviadosHoje()).isEqualTo(1);
    verify(envioService, times(1)).enviarTemplate(anyString(), anyString(), anyList());
  }

  @Test
  @DisplayName("fatura do cartão conta 1, não uma por compra; dois telefones = 1 lembrete")
  void faturaContaUmaEDoisTelefones() {
    Long fatura = fatura();
    for (int i = 0; i < 3; i++) {
      jdbc.update(
          "INSERT INTO conta_a_pagar (empresa_id, usuario_id, fatura_id, categoria_id, descricao,"
              + " valor, data, vencimento, origem) VALUES (?, ?, ?, ?, 'Compra', 10.00, ?, ?,"
              + " 'CARTAO')",
          empresaId,
          usuarioId,
          fatura,
          categoriaId,
          java.sql.Date.valueOf(HOJE.minusDays(20)),
          java.sql.Date.valueOf(HOJE.plusDays(1)));
    }
    telefone(usuarioId, "+5571999555666", true); // segundo telefone com o lembrete ligado

    assertThat(service.enviar(HOJE).enviados()).isEqualTo(1);

    // Luz (vencida) + Aluguel + Internet + 1 fatura = 4; total 1.780,40 + 30,00.
    verify(envioService, times(1))
        .enviarTemplate(
            anyString(), eq("lembrete_contas"), eq(List.of("4", "R$ 1.810,40", "13/03/2031")));
  }

  @Test
  @DisplayName("controle diário guarda só 30 dias")
  void retencaoDoControle() {
    jdbc.update(
        "INSERT INTO whatsapp_lembrete_enviado (usuario_id, dia, empresa_id) VALUES (?, ?, ?)",
        usuarioId,
        java.sql.Date.valueOf(HOJE.minusDays(31)),
        empresaId);

    service.enviar(HOJE);

    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM whatsapp_lembrete_enviado WHERE usuario_id = ? AND dia < ?",
                Integer.class,
                usuarioId,
                java.sql.Date.valueOf(HOJE)))
        .isZero();
  }

  @Test
  @DisplayName("HTTP: sem token 401; corpo inválido 400; ligar sem telefone 409; desligar 200")
  void endpoint() {
    org.springframework.http.HttpHeaders semToken = new org.springframework.http.HttpHeaders();
    semToken.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
    assertThat(
            rest.exchange(
                    "/api/whatsapp/lembrete",
                    org.springframework.http.HttpMethod.PUT,
                    new org.springframework.http.HttpEntity<>("{\"ativo\":true}", semToken),
                    String.class)
                .getStatusCode()
                .value())
        .isEqualTo(401);

    // admin@controle.com (seed) não tem telefone verificado.
    assertThat(put("{\"ativo\":true}").getStatusCode().value()).isEqualTo(409);
    assertThat(put("{}").getStatusCode().value()).isEqualTo(400);
    org.springframework.http.ResponseEntity<String> desligar = put("{\"ativo\":false}");
    assertThat(desligar.getStatusCode().value()).isEqualTo(200);
    assertThat(desligar.getBody()).contains("\"disponivel\":false");
    // Id no corpo não troca o alvo: o telefone do usuário do teste continua ligado.
    put("{\"ativo\":false,\"usuarioId\":" + usuarioId + "}");
    assertThat(lembreteDoTelefone(telefoneId)).isTrue();
  }

  private org.springframework.http.ResponseEntity<String> put(String corpo) {
    org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
    headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
    headers.setBearerAuth(login());
    return rest.exchange(
        "/api/whatsapp/lembrete",
        org.springframework.http.HttpMethod.PUT,
        new org.springframework.http.HttpEntity<>(corpo, headers),
        String.class);
  }

  private String login() {
    org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
    headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
    String corpo =
        rest.postForEntity(
                "/api/auth/login",
                new org.springframework.http.HttpEntity<>(
                    "{\"email\":\"admin@controle.com\",\"senha\":\"fixture-somente-testes-it\"}",
                    headers),
                String.class)
            .getBody();
    return corpo.replaceAll(".*\"token\"\\s*:\\s*\"([^\"]+)\".*", "$1");
  }

  private Long fatura() {
    Long documento =
        jdbc.queryForObject(
            "INSERT INTO importacao_documento (empresa_id, usuario_id, nome_arquivo,"
                + " tipo_documento, hash_sha256, tamanho_bytes, status)"
                + " VALUES (?, ?, 'lembrete-fatura.pdf', 'CARTAO', ?, 1, 'CONFIRMADO')"
                + " RETURNING id",
            Long.class,
            empresaId,
            usuarioId,
            String.format("%064d", System.nanoTime()));
    return jdbc.queryForObject(
        "INSERT INTO fatura_cartao (empresa_id, usuario_id, documento_id, mes_referencia,"
            + " data_vencimento, total) VALUES (?, ?, ?, ?, ?, 0) RETURNING id",
        Long.class,
        empresaId,
        usuarioId,
        documento,
        java.sql.Date.valueOf(HOJE.withDayOfMonth(1)),
        java.sql.Date.valueOf(HOJE.plusDays(1)));
  }

  @Test
  @DisplayName("só contas vencidas também geram lembrete; vencida há mais de 30 dias não")
  void soVencidas() {
    // Daqui a 10 dias, Aluguel/Internet/Luz já venceram (dentro dos 30 dias) e IPTU também.
    LocalDate depois = HOJE.plusDays(10);

    assertThat(service.enviar(depois).enviados()).isEqualTo(1);

    // Luz 180,50 + Aluguel 1.500,00 + Internet 99,90 + IPTU 400,00; "Esquecida" (41 dias) fica
    // fora.
    verify(envioService)
        .enviarTemplate(NUMERO, "lembrete_contas", List.of("4", "R$ 2.180,40", "23/03/2031"));
  }

  @Test
  @DisplayName("sem conta em aberto na janela não envia nem reserva o dia")
  void semContas() {
    LembreteVencimentoService.Execucao r = service.enviar(HOJE.plusYears(1));

    assertThat(r.semContas()).isEqualTo(1);
    assertThat(reservas()).isZero();
    verify(envioService, never()).enviarTemplate(anyString(), anyString(), anyList());
  }

  @Test
  @DisplayName("template vazio ou WhatsApp sem configuração: nada é enviado")
  void desligado() {
    LembreteVencimentoService semTemplate =
        new LembreteVencimentoService(
            telefoneRepository, contaRepository, envioService, jdbc, transacao, " ", 3, 30);
    assertThat(semTemplate.enviar(HOJE).enviados()).isZero();

    when(envioService.isConfigurado()).thenReturn(false);
    assertThat(service.enviar(HOJE).enviados()).isZero();

    verify(envioService, never()).enviarTemplate(anyString(), anyString(), anyList());
    assertThat(reservas()).isZero();
  }

  @Test
  @DisplayName("usuário desativado ou telefone não verificado não recebe")
  void soUsuarioAtivoETelefoneVerificado() {
    jdbc.update("UPDATE usuario SET ativo = false WHERE id = ?", usuarioId);
    assertThat(service.enviar(HOJE).enviados()).isZero();

    jdbc.update("UPDATE usuario SET ativo = true WHERE id = ?", usuarioId);
    jdbc.update("UPDATE usuario_telefone SET verificado_em = NULL WHERE id = ?", telefoneId);
    assertThat(service.enviar(HOJE).enviados()).isZero();
    verify(envioService, never()).enviarTemplate(anyString(), anyString(), anyList());
  }

  @Test
  @DisplayName("opt-in: o usuário liga e desliga nos próprios telefones; sem telefone, 409")
  void optIn() {
    assertThat(telefoneService.preferenciaLembrete(empresaId, outroUsuarioId).ativo()).isFalse();

    UsuarioTelefoneService.PreferenciaLembrete ligado =
        telefoneService.definirLembrete(empresaId, outroUsuarioId, true);

    assertThat(ligado.ativo()).isTrue();
    assertThat(ligado.telefone()).doesNotContain("333444");
    assertThat(lembreteDoTelefone(outroTelefoneId)).isTrue();
    // Não mexe no telefone de outro usuário.
    telefoneService.definirLembrete(empresaId, outroUsuarioId, false);
    assertThat(lembreteDoTelefone(telefoneId)).isTrue();

    jdbc.update("DELETE FROM usuario_telefone WHERE id = ?", outroTelefoneId);
    assertThatThrownBy(() -> telefoneService.definirLembrete(empresaId, outroUsuarioId, true))
        .isInstanceOf(OperacaoConflitanteException.class);
    assertThat(telefoneService.preferenciaLembrete(empresaId, outroUsuarioId).disponivel())
        .isFalse();
  }

  private Long usuario(String email) {
    return jdbc.queryForObject(
        "INSERT INTO usuario (empresa_id, email, senha_hash, nome, role, ativo)"
            + " VALUES (?, ?, 'hash-fixture', 'Usuario Lembrete', 'USER', true) RETURNING id",
        Long.class,
        empresaId,
        email);
  }

  private Long telefone(Long dono, String numero, boolean lembrete) {
    return jdbc.queryForObject(
        "INSERT INTO usuario_telefone (empresa_id, usuario_id, numero_e164, verificado_em, ativo,"
            + " lembrete_vencimento) VALUES (?, ?, ?, now(), true, ?) RETURNING id",
        Long.class,
        empresaId,
        dono,
        numero,
        lembrete);
  }

  private void conta(
      Long dono, String descricao, String valor, LocalDate vencimento, boolean pago) {
    jdbc.update(
        "INSERT INTO conta_a_pagar (empresa_id, usuario_id, categoria_id, descricao, valor, data,"
            + " vencimento, origem, pago) VALUES (?, ?, ?, ?, ?, ?, ?, 'MANUAL', ?)",
        empresaId,
        dono,
        categoriaId,
        descricao,
        new BigDecimal(valor),
        java.sql.Date.valueOf(HOJE.minusDays(30)),
        java.sql.Date.valueOf(vencimento),
        pago);
  }

  private int reservas() {
    return jdbc.queryForObject(
        "SELECT count(*) FROM whatsapp_lembrete_enviado WHERE empresa_id = ?",
        Integer.class,
        empresaId);
  }

  private boolean lembreteDoTelefone(Long id) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT lembrete_vencimento FROM usuario_telefone WHERE id = ?", Boolean.class, id));
  }
}
