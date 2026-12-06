package com.controlefinanceiro.importacao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.categoria.CategoriaRepository;
import com.controlefinanceiro.common.ServicoIaIndisponivelException;
import com.controlefinanceiro.common.UsuarioAuth;
import com.controlefinanceiro.conta.ContaAPagarRepository;
import com.controlefinanceiro.conta.FaturaCartaoRepository;
import com.controlefinanceiro.empresa.Empresa;
import com.controlefinanceiro.importacao.model.ImportacaoDocumento;
import com.controlefinanceiro.importacao.model.ImportacaoFatura;
import com.controlefinanceiro.importacao.model.ImportacaoItem;
import com.controlefinanceiro.lancamento.LancamentoRepository;
import com.controlefinanceiro.usuario.Usuario;
import com.controlefinanceiro.usuario.UsuarioRepository;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * Testes de unidade de {@link ImportacaoService} (fase 5, 05-04-t4): orquestração da análise com
 * mocks (sem banco, sem rede, sem IA real).
 *
 * <p>SecurityContext populado com principal {@link UsuarioAuth} — é por aí que {@link
 * com.controlefinanceiro.common.TenantContext} lê o tenant (R3). A transação usa um {@link
 * PlatformTransactionManager} mockado: o {@link TransactionTemplate} executa o callback sem banco.
 */
class ImportacaoServiceTest {

  private static final Long EMPRESA_ID = 1L;
  private static final String EMAIL = "usuario@test.com";

  private PdfTextoExtractor pdfTextoExtractor;
  private IaExtracaoService iaExtracaoService;
  private LimiteImportacaoService limiteImportacao;
  private MapeadorCategoria mapeadorCategoria;
  private ImportacaoDocumentoRepository documentoRepository;
  private ImportacaoItemRepository itemRepository;
  private ImportacaoFaturaRepository faturaRepository;
  private LancamentoRepository lancamentoRepository;
  private UsuarioRepository usuarioRepository;
  private ImportacaoService service;
  private Empresa empresa;

  @BeforeEach
  void setup() {
    pdfTextoExtractor = mock(PdfTextoExtractor.class);
    iaExtracaoService = mock(IaExtracaoService.class);
    limiteImportacao = mock(LimiteImportacaoService.class);
    mapeadorCategoria = mock(MapeadorCategoria.class);
    documentoRepository = mock(ImportacaoDocumentoRepository.class);
    itemRepository = mock(ImportacaoItemRepository.class);
    faturaRepository = mock(ImportacaoFaturaRepository.class);
    FaturaCartaoRepository faturaCartaoRepository = mock(FaturaCartaoRepository.class);
    ContaAPagarRepository contaAPagarRepository = mock(ContaAPagarRepository.class);
    CategoriaRepository categoriaRepository = mock(CategoriaRepository.class);
    lancamentoRepository = mock(LancamentoRepository.class);
    usuarioRepository = mock(UsuarioRepository.class);

    service =
        new ImportacaoService(
            pdfTextoExtractor,
            iaExtracaoService,
            limiteImportacao,
            mapeadorCategoria,
            new AnalisadorConsolidado(),
            documentoRepository,
            itemRepository,
            faturaRepository,
            faturaCartaoRepository,
            contaAPagarRepository,
            categoriaRepository,
            lancamentoRepository,
            usuarioRepository,
            new TransactionTemplate(mock(PlatformTransactionManager.class)));

    // R3: principal do token no SecurityContext — TenantContext lê daqui (autenticado: 3º arg).
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(
                new UsuarioAuth(EMAIL, EMPRESA_ID, 7L, 0, "ADMIN"), null, List.of()));

    empresa = new Empresa();
    empresa.setId(EMPRESA_ID);
    empresa.setNome("Empresa X");
    Usuario usuario = new Usuario();
    usuario.setId(7L);
    usuario.setEmail(EMAIL);
    usuario.setEmpresa(empresa);
    when(usuarioRepository.findByEmail(EMAIL)).thenReturn(Optional.of(usuario));
    when(usuarioRepository.findByIdAndEmpresaId(7L, EMPRESA_ID)).thenReturn(Optional.of(usuario));

    // save devolve a própria entidade com id atribuído (simula IDENTITY).
    when(documentoRepository.save(any(ImportacaoDocumento.class)))
        .thenAnswer(
            inv -> {
              ImportacaoDocumento d = inv.getArgument(0);
              if (d.getId() == null) {
                d.setId(100L);
              }
              return d;
            });
    when(itemRepository.save(any(ImportacaoItem.class)))
        .thenAnswer(
            inv -> {
              ImportacaoItem i = inv.getArgument(0);
              if (i.getId() == null) {
                i.setId(500L);
              }
              return i;
            });
    when(faturaRepository.save(any(ImportacaoFatura.class))).thenAnswer(inv -> inv.getArgument(0));

    when(categoriaRepository.findByEmpresaId(EMPRESA_ID)).thenReturn(List.of());
    when(mapeadorCategoria.mapear(any(), any(), anyList()))
        .thenReturn(new MapeadorCategoria.ResultadoMapeamento(9L, "Outros", false));
    when(mapeadorCategoria.tipoCategoria(any()))
        .thenAnswer(inv -> "RECEITA".equals(inv.getArgument(0)) ? "ENTRADA" : "SAIDA");
  }

  @AfterEach
  void limparContexto() {
    SecurityContextHolder.clearContext();
  }

  /* ============================ validação do lote ============================ */

  @Test
  @DisplayName("lote vazio → ArquivoInvalidoException (400)")
  void loteVazioRejeitado() {
    assertThatThrownBy(() -> service.analisar(new MultipartFile[0]))
        .isInstanceOf(ArquivoInvalidoException.class)
        .hasMessageContaining("pelo menos um arquivo");
  }

  @Test
  @DisplayName("lote com mais de 10 arquivos → ArquivoInvalidoException (cota da IA)")
  void loteDemaisArquivosRejeitado() {
    MultipartFile[] arquivos = new MultipartFile[11];
    for (int i = 0; i < arquivos.length; i++) {
      arquivos[i] = pdfValido("arquivo-" + i + ".pdf");
    }

    assertThatThrownBy(() -> service.analisar(arquivos))
        .isInstanceOf(ArquivoInvalidoException.class)
        .hasMessageContaining("no máximo");
  }

  @Test
  @DisplayName("lote vazio é rejeitado antes de reservar qualquer cota")
  void loteVazioNaoConsomeCota() {
    assertThatThrownBy(() -> service.analisar(new MultipartFile[0]))
        .isInstanceOf(ArquivoInvalidoException.class);

    verifyNoInteractions(limiteImportacao);
  }

  @Test
  @DisplayName("lote acima de 10 é rejeitado antes de reservar qualquer cota")
  void loteDemaisArquivosNaoConsomeCota() {
    MultipartFile[] arquivos = new MultipartFile[11];
    for (int i = 0; i < arquivos.length; i++) {
      arquivos[i] = pdfValido("arquivo-" + i + ".pdf");
    }

    assertThatThrownBy(() -> service.analisar(arquivos))
        .isInstanceOf(ArquivoInvalidoException.class);

    verifyNoInteractions(limiteImportacao);
  }

  @Test
  @DisplayName("limite estourado no primeiro arquivo → 429, sem ler PDF")
  void limiteNoPrimeiroArquivoLanca429() {
    doThrow(new LimiteImportacaoExcedidoException("limite diário atingido"))
        .when(limiteImportacao)
        .reservarUm(EMPRESA_ID, 7L);

    assertThatThrownBy(() -> service.analisar(new MultipartFile[] {pdfValido("a.pdf")}))
        .isInstanceOf(LimiteImportacaoExcedidoException.class)
        .hasMessageContaining("limite diário");
    verifyNoInteractions(pdfTextoExtractor);
  }

  @Test
  @DisplayName("limite estourado no meio do lote → anteriores ANALISADO, restantes ERRO")
  void limiteNoMeioDoLoteMarcaRestantes() throws IOException {
    doNothing()
        .doThrow(new LimiteImportacaoExcedidoException("limite diário atingido"))
        .when(limiteImportacao)
        .reservarUm(EMPRESA_ID, 7L);
    when(pdfTextoExtractor.extrair(any())).thenReturn("extrato pix transferência");
    when(iaExtracaoService.extrair(anyString(), anyList(), anyString(), any()))
        .thenReturn(
            new IaExtracaoService.ResultadoExtracao(
                List.of(), null, "m1", false, List.of(), String.valueOf(EMPRESA_ID)));

    ImportacaoService.ResultadoAnalise resultado =
        service.analisar(
            new MultipartFile[] {
              pdfValido(" primeiro.pdf"), pdfValido("segundo.pdf"), pdfValido("terceiro.pdf")
            });

    assertThat(resultado.documentos())
        .extracting(ImportacaoService.DocumentoAnalise::status)
        .containsExactly("ANALISADO", "ERRO", "ERRO");
    assertThat(resultado.documentos().get(1).mensagem()).contains("limite diário");
    assertThat(resultado.documentos().get(2).mensagem()).contains("limite diário");
    verify(pdfTextoExtractor, times(1)).extrair(any());
  }

  @Test
  @DisplayName("arquivo com content-type não-PDF vira status ERRO, sem derrubar o lote")
  void arquivoNaoPdfViraErro() {
    MockMultipartFile texto =
        new MockMultipartFile("arquivos", "nota.txt", "text/plain", "conteúdo".getBytes());

    ImportacaoService.ResultadoAnalise resultado = service.analisar(new MultipartFile[] {texto});

    assertThat(resultado.documentos()).hasSize(1);
    assertThat(resultado.documentos().get(0).status()).isEqualTo("ERRO");
    assertThat(resultado.documentos().get(0).mensagem()).contains("não é um PDF");
    verify(iaExtracaoService, never()).extrair(anyString(), anyList(), anyString(), any());
    verify(limiteImportacao).liberar(7L, 1);
  }

  @Test
  @DisplayName("arquivo sem magic bytes %PDF vira status ERRO (D-04)")
  void magicBytesInvalidosViraErro() {
    MockMultipartFile falso =
        new MockMultipartFile("arquivos", "falso.pdf", "application/pdf", "não é pdf".getBytes());

    ImportacaoService.ResultadoAnalise resultado = service.analisar(new MultipartFile[] {falso});

    assertThat(resultado.documentos()).hasSize(1);
    assertThat(resultado.documentos().get(0).status()).isEqualTo("ERRO");
    assertThat(resultado.documentos().get(0).mensagem()).contains("não é um PDF válido");
  }

  @Test
  @DisplayName("arquivo vazio no lote vira status ERRO")
  void arquivoVazioViraErro() {
    MockMultipartFile vazio =
        new MockMultipartFile("arquivos", "vazio.pdf", "application/pdf", new byte[0]);

    ImportacaoService.ResultadoAnalise resultado = service.analisar(new MultipartFile[] {vazio});

    assertThat(resultado.documentos()).hasSize(1);
    assertThat(resultado.documentos().get(0).status()).isEqualTo("ERRO");
    assertThat(resultado.documentos().get(0).mensagem()).contains("vazio");
  }

  @Test
  @DisplayName("PDF que quebra o PDFBox (o extrator devolve IOException) vira ERRO só dele")
  void pdfQueQuebraOPdfboxViraErroDoArquivo() throws IOException {
    when(pdfTextoExtractor.extrair(any()))
        .thenThrow(new IOException("PDF inválido: IllegalStateException xref"))
        .thenReturn("extrato pix transferência");
    when(iaExtracaoService.extrair(anyString(), anyList(), anyString(), any()))
        .thenReturn(
            new IaExtracaoService.ResultadoExtracao(
                List.of(), null, "m", false, List.of(), String.valueOf(EMPRESA_ID)));

    ImportacaoService.ResultadoAnalise resultado =
        service.analisar(new MultipartFile[] {pdfValido("quebrado.pdf"), pdfValido("ok.pdf")});

    assertThat(resultado.documentos()).hasSize(2);
    assertThat(resultado.documentos().get(0).status()).isEqualTo("ERRO");
    assertThat(resultado.documentos().get(0).mensagem())
        .isEqualTo("Falha ao ler o arquivo.")
        .doesNotContain("xref");
    assertThat(resultado.documentos().get(1).status()).isNotEqualTo("ERRO");
  }

  /* ============================ caminho feliz ============================ */

  @Test
  @DisplayName("PDF válido: status ANALISADO, staging gravado, categoria mapeada")
  void pdfValidoEhAnalisado() throws IOException {
    when(pdfTextoExtractor.extrair(any())).thenReturn("fatura cartão vencimento 2026-12-10");
    when(iaExtracaoService.extrair(anyString(), anyList(), anyString(), any()))
        .thenReturn(
            new IaExtracaoService.ResultadoExtracao(
                List.of(
                    new IaExtracaoService.ItemExtraido(
                        LocalDate.of(2026, 11, 3),
                        "Almoço no restaurante",
                        new BigDecimal("45.00"),
                        "DESPESA_PAGA",
                        "Alimentação",
                        "CARTAO",
                        1,
                        3)),
                new IaExtracaoService.FaturaExtraida(
                    new BigDecimal("1500.00"),
                    LocalDate.of(2026, 12, 10),
                    LocalDate.of(2026, 11, 1)),
                "google/gemma-4-31b-it:free",
                false,
                List.of(),
                String.valueOf(EMPRESA_ID)));

    ImportacaoService.ResultadoAnalise resultado =
        service.analisar(new MultipartFile[] {pdfValido("fatura.pdf")});

    assertThat(resultado.documentos()).hasSize(1);
    ImportacaoService.DocumentoAnalise doc = resultado.documentos().get(0);
    assertThat(doc.status()).isEqualTo("ANALISADO");
    assertThat(doc.documentoId()).isEqualTo(100L);
    assertThat(doc.tipoDocumento()).isEqualTo("CARTAO");
    assertThat(doc.modeloUsado()).isEqualTo("google/gemma-4-31b-it:free");
    assertThat(doc.degradado()).isFalse();

    // staging: documento + 1 item; fatura salva e vinculada
    verify(documentoRepository).save(any(ImportacaoDocumento.class));
    verify(itemRepository).save(any(ImportacaoItem.class));
    verify(faturaRepository).save(any(ImportacaoFatura.class));

    // item devolvido com id de staging, categoriaId resolvida e origem da classificação local
    assertThat(doc.itens()).hasSize(1);
    ImportacaoService.ItemAnalise item = doc.itens().get(0);
    assertThat(item.id()).isEqualTo(500L);
    assertThat(item.categoriaId()).isEqualTo(9L);
    assertThat(item.valor().scale()).isEqualTo(2); // NUMERIC(14,2)
    assertThat(item.origem()).isEqualTo("CARTAO");
  }

  @Test
  @DisplayName(
      "duas linhas idênticas no mesmo documento geram ocorrências 0/1 e alerta DUPLICIDADE")
  void linhasIdenticasGeramOcorrencias() throws IOException {
    LocalDate data = LocalDate.of(2026, 11, 3);
    BigDecimal valor = new BigDecimal("45.00");
    IaExtracaoService.ItemExtraido linha =
        new IaExtracaoService.ItemExtraido(
            data, "Café", valor, "DESPESA_PAGA", "Categoria IA", "CARTAO", null, null);
    when(pdfTextoExtractor.extrair(any())).thenReturn("fatura cartão");
    when(iaExtracaoService.extrair(anyString(), anyList(), anyString(), any()))
        .thenReturn(
            new IaExtracaoService.ResultadoExtracao(
                List.of(linha, linha), null, "m1", false, List.of(), String.valueOf(EMPRESA_ID)));

    service.analisar(new MultipartFile[] {pdfValido("fatura.pdf")});

    ArgumentCaptor<ImportacaoItem> captor = ArgumentCaptor.forClass(ImportacaoItem.class);
    verify(itemRepository, times(2)).save(captor.capture());
    List<ImportacaoItem> itens = captor.getAllValues();

    assertThat(itens).extracting(ImportacaoItem::getOcorrenciaDedupe).containsExactly(0, 1);
    assertThat(itens.get(0).getChaveDedupe())
        .isEqualTo(Deduplicador.gerarChaveDedupe("SAIDA", data, valor, "Outros", "Café", 0))
        .isNotEqualTo(itens.get(1).getChaveDedupe());
    assertThat(itens.get(1).getAlerta()).contains("DUPLICIDADE");
  }

  @Test
  @DisplayName("duplicata de outro documento vira alerta DUPLICADO_EXTERNO, sem bloquear")
  void duplicataExternaGeraAlerta() throws IOException {
    LocalDate data = LocalDate.of(2026, 11, 3);
    BigDecimal valor = new BigDecimal("45.00");
    String existente = Deduplicador.gerarChaveDedupe("SAIDA", data, valor, "Outros", "Café", 0);
    when(lancamentoRepository.findChavesDedupeByEmpresaIdAndUsuarioId(
            org.mockito.ArgumentMatchers.eq(EMPRESA_ID),
            org.mockito.ArgumentMatchers.eq(7L),
            org.mockito.ArgumentMatchers.argThat(chaves -> chaves.contains(existente))))
        .thenReturn(List.of(existente));
    when(pdfTextoExtractor.extrair(any())).thenReturn("fatura cartão");
    when(iaExtracaoService.extrair(anyString(), anyList(), anyString(), any()))
        .thenReturn(
            new IaExtracaoService.ResultadoExtracao(
                List.of(
                    new IaExtracaoService.ItemExtraido(
                        data, "Café", valor, "DESPESA_PAGA", "Categoria IA", "CARTAO", null, null)),
                null,
                "m1",
                false,
                List.of(),
                String.valueOf(EMPRESA_ID)));

    service.analisar(new MultipartFile[] {pdfValido("fatura.pdf")});

    ArgumentCaptor<ImportacaoItem> captor = ArgumentCaptor.forClass(ImportacaoItem.class);
    verify(itemRepository).save(captor.capture());
    assertThat(captor.getValue().getAlerta()).contains("DUPLICADO_EXTERNO");
    assertThat(captor.getValue().getStatus()).isEqualTo("PENDENTE");
  }

  @Test
  @DisplayName("fase 5: com motor injetado (ai.motor), a extração passa pelo MotorIa")
  void extracaoPassaPeloMotorAtivo() throws IOException {
    com.controlefinanceiro.ai.motor.MotorIa motor =
        org.mockito.Mockito.mock(com.controlefinanceiro.ai.motor.MotorIa.class);
    when(motor.extrair(anyString(), anyList(), anyString(), any()))
        .thenReturn(
            new IaExtracaoService.ResultadoExtracao(
                List.of(), null, "m/spring", false, List.of(), String.valueOf(EMPRESA_ID)));
    service.setMotorIa(motor);
    when(pdfTextoExtractor.extrair(any())).thenReturn("extrato pix transferência");

    service.analisar(new MultipartFile[] {pdfValido("extrato.pdf")});

    verify(motor).extrair(anyString(), anyList(), anyString(), any());
    verify(iaExtracaoService, never()).extrair(anyString(), anyList(), anyString(), any());
  }

  @Test
  @DisplayName("staging não grava lancamento nem conta_a_pagar (D-02: confirmação é 05-05)")
  void analisarNaoGravaDefinitivo() throws IOException {
    when(pdfTextoExtractor.extrair(any())).thenReturn("extrato pix transferência");
    when(iaExtracaoService.extrair(anyString(), anyList(), anyString(), any()))
        .thenReturn(
            new IaExtracaoService.ResultadoExtracao(
                List.of(), null, "m1", false, List.of(), String.valueOf(EMPRESA_ID)));

    service.analisar(new MultipartFile[] {pdfValido("extrato.pdf")});

    // nada em lancamento/conta_a_pagar: o repositório de lançamentos é usado só para ler chaves
    // dedupe; confirmação grava em 05-05, não aqui (D-02).
    verify(lancamentoRepository, never()).save(any());
  }

  @Test
  @DisplayName("categoria sem correspondência → alerta REVISAR_CATEGORIA no item (D-25)")
  void categoriaDesconhecidaGeraAlerta() throws IOException {
    when(mapeadorCategoria.mapear(any(), any(), anyList()))
        .thenReturn(new MapeadorCategoria.ResultadoMapeamento(9L, "Outros", true));
    when(pdfTextoExtractor.extrair(any())).thenReturn("fatura cartão");
    when(iaExtracaoService.extrair(anyString(), anyList(), anyString(), any()))
        .thenReturn(
            new IaExtracaoService.ResultadoExtracao(
                List.of(
                    new IaExtracaoService.ItemExtraido(
                        LocalDate.of(2026, 11, 3),
                        "Compra em loja exótica",
                        new BigDecimal("99.90"),
                        "DESPESA_PAGA",
                        "Loja Exótica",
                        "CARTAO",
                        null,
                        null)),
                null,
                "m1",
                false,
                List.of(),
                String.valueOf(EMPRESA_ID)));

    ImportacaoService.ResultadoAnalise resultado =
        service.analisar(new MultipartFile[] {pdfValido("fatura.pdf")});

    assertThat(resultado.documentos().get(0).itens().get(0).alerta())
        .contains("REVISAR_CATEGORIA")
        .contains("Loja Exótica");
  }

  /* ============================ duplicidade de arquivo ============================ */

  @Test
  @DisplayName("mesmo SHA-256 já importado → status DUPLICADO, IA não chamada")
  void arquivoDuplicado() {
    when(documentoRepository.findByEmpresaIdAndUsuarioIdAndHashSha256(
            eq(EMPRESA_ID), eq(7L), anyString()))
        .thenReturn(new ImportacaoDocumento());

    ImportacaoService.ResultadoAnalise resultado =
        service.analisar(new MultipartFile[] {pdfValido("fatura.pdf")});

    assertThat(resultado.documentos()).hasSize(1);
    assertThat(resultado.documentos().get(0).status()).isEqualTo("DUPLICADO");
    verify(iaExtracaoService, never()).extrair(anyString(), anyList(), anyString(), any());
    verify(itemRepository, never()).save(any());
    verify(limiteImportacao).liberar(7L, 1);
  }

  /* ============================ PDF sem texto ============================ */

  @Test
  @DisplayName("PDF digitalizado → status SEM_TEXTO, documento no histórico, lote segue")
  void pdfSemTexto() throws IOException {
    when(pdfTextoExtractor.extrair(any())).thenThrow(new SemTextoExtraivelException("sem texto"));

    ImportacaoService.ResultadoAnalise resultado =
        service.analisar(new MultipartFile[] {pdfValido("digitalizado.pdf")});

    assertThat(resultado.documentos()).hasSize(1);
    assertThat(resultado.documentos().get(0).status()).isEqualTo("SEM_TEXTO");
    assertThat(resultado.documentos().get(0).mensagem()).contains("digitalizado");
    verify(documentoRepository).save(any(ImportacaoDocumento.class));
    verify(iaExtracaoService, never()).extrair(anyString(), anyList(), anyString(), any());
    verify(limiteImportacao).liberar(7L, 1);
  }

  @Test
  @DisplayName("nome de arquivo acima de 255 é truncado sem partir um par surrogate")
  void nomeDeArquivoLongoETruncado() throws IOException {
    when(pdfTextoExtractor.extrair(any())).thenThrow(new SemTextoExtraivelException("sem texto"));

    service.analisar(
        new MultipartFile[] {
          pdfValido("a".repeat(300) + ".pdf"), pdfValido("a".repeat(254) + "😀.pdf")
        });

    ArgumentCaptor<ImportacaoDocumento> captor = ArgumentCaptor.forClass(ImportacaoDocumento.class);
    verify(documentoRepository, times(2)).save(captor.capture());
    assertThat(captor.getAllValues())
        .extracting(ImportacaoDocumento::getNomeArquivo)
        .containsExactly("a".repeat(255), "a".repeat(254));
  }

  /* ============================ IA indisponível ============================ */

  @Test
  @DisplayName("IA fora em todos os arquivos → 503 (nenhum documento analisado)")
  void iaForaEmTodosLanca503() throws IOException {
    when(pdfTextoExtractor.extrair(any())).thenReturn("fatura cartão");
    when(iaExtracaoService.extrair(anyString(), anyList(), anyString(), any()))
        .thenThrow(new ServicoIaIndisponivelException("IA fora"));

    assertThatThrownBy(
            () -> service.analisar(new MultipartFile[] {pdfValido("a.pdf"), pdfValido("b.pdf")}))
        .isInstanceOf(ServicoIaIndisponivelException.class)
        .hasMessageContaining("indisponível");
    verify(limiteImportacao, never()).liberar(any(), org.mockito.ArgumentMatchers.anyInt());
  }

  @Test
  @DisplayName("IA fora em um arquivo, outro analisado → lote responde com ERRO no arquivo")
  void iaForaEmUmArquivoNaoDerrubaLote() throws IOException {
    when(pdfTextoExtractor.extrair(any())).thenReturn("extrato pix");
    when(iaExtracaoService.extrair(anyString(), anyList(), anyString(), any()))
        .thenReturn(
            new IaExtracaoService.ResultadoExtracao(
                List.of(), null, "m1", false, List.of(), String.valueOf(EMPRESA_ID)))
        .thenThrow(new ServicoIaIndisponivelException("IA fora"));

    ImportacaoService.ResultadoAnalise resultado =
        service.analisar(new MultipartFile[] {pdfValido("ok.pdf"), pdfValido("falha.pdf")});

    assertThat(resultado.documentos()).hasSize(2);
    assertThat(resultado.documentos().stream().map(ImportacaoService.DocumentoAnalise::status))
        .containsExactly("ANALISADO", "ERRO");
  }

  /* ============================ consulta e descarte ============================ */

  @Test
  @DisplayName("listar devolve página do tenant com resumos")
  void listarPaginaDoTenant() {
    ImportacaoDocumento doc = documento(7L, "ANALISADO");
    when(documentoRepository.findByEmpresaIdAndUsuarioIdOrderByIdDesc(
            eq(EMPRESA_ID), eq(7L), any()))
        .thenReturn(new PageImpl<>(List.of(doc), PageRequest.of(0, 20), 1));

    Page<ImportacaoService.DocumentoResumo> pagina = service.listar(PageRequest.of(0, 20));

    assertThat(pagina.getTotalElements()).isEqualTo(1);
    assertThat(pagina.getContent().get(0).id()).isEqualTo(7L);
    assertThat(pagina.getContent().get(0).status()).isEqualTo("ANALISADO");
  }

  @Test
  @DisplayName("detalhar devolve documento + itens + fatura + resumo")
  void detalharDocumento() {
    ImportacaoDocumento doc = documento(7L, "ANALISADO");
    when(documentoRepository.findByIdAndEmpresaIdAndUsuarioId(7L, EMPRESA_ID, 7L))
        .thenReturn(Optional.of(doc));

    ImportacaoItem item = new ImportacaoItem();
    item.setId(500L);
    item.setData(LocalDate.of(2026, 11, 3));
    item.setDescricao("Almoço");
    item.setValor(new BigDecimal("45.00"));
    item.setTipo("DESPESA_PAGA");
    item.setCategoriaNome("Alimentação");
    item.setCategoriaId(1L);
    item.setOrigem("CARTAO");
    when(itemRepository.findByDocumentoIdAndEmpresaIdAndUsuarioId(7L, EMPRESA_ID, 7L))
        .thenReturn(List.of(item));
    when(faturaRepository.findByDocumentoIdAndEmpresaIdAndUsuarioId(7L, EMPRESA_ID, 7L))
        .thenReturn(null);

    ImportacaoService.DocumentoDetalhe detalhe = service.detalhar(7L);

    assertThat(detalhe.id()).isEqualTo(7L);
    assertThat(detalhe.itens()).hasSize(1);
    assertThat(detalhe.fatura()).isNull();
    assertThat(detalhe.resumo().totalPago()).isEqualByComparingTo("45.00");
  }

  @Test
  @DisplayName("detalhar documento de outra empresa → 404 (isolamento R3)")
  void detalharDeOutraEmpresaLanca404() {
    when(documentoRepository.findByIdAndEmpresaIdAndUsuarioId(99L, EMPRESA_ID, 7L))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.detalhar(99L))
        .isInstanceOf(ImportacaoNaoEncontradaException.class);
  }

  @Test
  @DisplayName("descartar importação pendente → status DESCARTADO")
  void descartarPendente() {
    ImportacaoDocumento doc = documento(7L, "ANALISADO");
    when(documentoRepository.travar(7L, EMPRESA_ID, 7L)).thenReturn(Optional.of(doc));

    service.descartar(7L);

    assertThat(doc.getStatus()).isEqualTo("DESCARTADO");
    verify(documentoRepository).save(doc);
  }

  @Test
  @DisplayName("descartar importação já confirmada → 409 (estado inválido)")
  void descartarConfirmadaLanca409() {
    ImportacaoDocumento doc = documento(7L, "CONFIRMADO");
    when(documentoRepository.travar(7L, EMPRESA_ID, 7L)).thenReturn(Optional.of(doc));

    assertThatThrownBy(() -> service.descartar(7L))
        .isInstanceOf(ImportacaoEstadoInvalidoException.class);
    verify(documentoRepository, never()).save(any());
  }

  @Test
  @DisplayName("descartar inexistente → 404")
  void descartarInexistenteLanca404() {
    when(documentoRepository.travar(42L, EMPRESA_ID, 7L)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.descartar(42L))
        .isInstanceOf(ImportacaoNaoEncontradaException.class);
  }

  /* ============================ fixtures ============================ */

  /** PDF falso válido para o fluxo (bytes %PDF suficientes para o extrator mockado). */
  private static MockMultipartFile pdfValido(String nome) {
    byte[] bytes = "%PDF-1.4 conteudo de teste".getBytes(StandardCharsets.UTF_8);
    return new MockMultipartFile("arquivos", nome, "application/pdf", bytes);
  }

  private static ImportacaoDocumento documento(Long id, String status) {
    ImportacaoDocumento doc = new ImportacaoDocumento();
    doc.setId(id);
    doc.setNomeArquivo("fatura-" + id + ".pdf");
    doc.setTipoDocumento("CARTAO");
    doc.setHashSha256("hash-" + id);
    doc.setTamanhoBytes(1234);
    doc.setStatus(status);
    return doc;
  }
}
