package com.controlefinanceiro.importacao;

import java.io.IOException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Extração de texto de PDF no backend (sem OCR — custo zero).
 *
 * <p>Usa Apache PDFBox {@link PDFTextStripper}. O PDF bruto nunca é persistido (LGPD); apenas o
 * texto extraído é devolvido para sanitização e envio à IA.
 */
@Component
public class PdfTextoExtractor {

  private static final Logger LOG = LoggerFactory.getLogger(PdfTextoExtractor.class);
  private static final int LIMITE_MINIMO_CARACTERES = 5;

  private final int maxPaginas;
  private final int maxCaracteres;
  private final long maxMemoriaBytes;

  public PdfTextoExtractor(
      @Value("${importacao.max-paginas:200}") int maxPaginas,
      @Value("${importacao.max-caracteres:200000}") int maxCaracteres) {
    this(maxPaginas, maxCaracteres, 64L * 1024 * 1024);
  }

  /**
   * @param maxMemoriaBytes teto do conteúdo descomprimido (Flate) do PDF e do cache de streams do
   *     PDFBox; acima disso o arquivo é recusado (bomba de descompressão)
   */
  @org.springframework.beans.factory.annotation.Autowired
  public PdfTextoExtractor(
      @Value("${importacao.max-paginas:200}") int maxPaginas,
      @Value("${importacao.max-caracteres:200000}") int maxCaracteres,
      @Value("${importacao.max-memoria-bytes:67108864}") long maxMemoriaBytes) {
    this.maxPaginas = maxPaginas;
    this.maxCaracteres = maxCaracteres;
    this.maxMemoriaBytes = maxMemoriaBytes;
  }

  /**
   * Extrai o texto bruto do PDF.
   *
   * @param pdfBytes bytes do arquivo PDF
   * @return texto extraído (nunca nulo)
   * @throws PdfDemasiadoGrandeException se exceder páginas ou caracteres configurados
   * @throws SemTextoExtraivelException se não houver texto extraível
   * @throws IOException se o arquivo não for um PDF válido
   */
  public String extrair(byte[] pdfBytes) throws IOException {
    // Um PDF por vez por permissão: dois PDFs grandes em paralelo não somam no heap de 512 MB.
    try {
      PERMISSOES.acquire();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Leitura do PDF interrompida", e);
    }
    try {
      return extrairComPermissao(pdfBytes);
    } catch (PdfDemasiadoGrandeException | SemTextoExtraivelException e) {
      throw e; // recusas do próprio extrator, com mensagem para o usuário
    } catch (RuntimeException e) {
      // PDF malformado pode estourar RuntimeException no PDFBox: é problema do arquivo, não do
      // sistema. Sem a mensagem do PDFBox para o usuário.
      throw new IOException("PDF inválido: " + e.getClass().getSimpleName(), e);
    } finally {
      PERMISSOES.release();
    }
  }

  /** PDFs lidos ao mesmo tempo (limite de memória da instância). */
  private static final java.util.concurrent.Semaphore PERMISSOES =
      new java.util.concurrent.Semaphore(2);

  private String extrairComPermissao(byte[] pdfBytes) throws IOException {
    try (PDDocument documento =
        Loader.loadPDF(
            pdfBytes,
            "",
            null,
            null,
            MemoryUsageSetting.setupMainMemoryOnly(maxMemoriaBytes).streamCache)) {
      verificarDescompressao(documento);
      int paginas = documento.getNumberOfPages();
      if (paginas > maxPaginas) {
        throw new PdfDemasiadoGrandeException(
            "PDF excede o limite de %d páginas (informado: %d)".formatted(maxPaginas, paginas));
      }

      PDFTextStripper stripper = new PDFTextStripper();
      stripper.setSortByPosition(true);
      stripper.setEndPage(maxPaginas);
      String texto = stripper.getText(documento);

      if (texto == null || texto.trim().length() < LIMITE_MINIMO_CARACTERES) {
        throw new SemTextoExtraivelException(
            "PDF sem texto extraível (possivelmente digitalizado ou imagem).");
      }

      if (texto.length() > maxCaracteres) {
        texto = texto.substring(0, maxCaracteres);
        LOG.warn("Texto do PDF truncado a {} caracteres", maxCaracteres);
      }

      return texto;
    }
  }

  /**
   * Bomba de descompressão: o {@code MemoryUsageSetting} NÃO limita o FlateDecode (o PDFBox
   * decodifica cada stream num buffer em memória sem teto). Antes de extrair o texto, infla os
   * streams Flate contando bytes e para acima de {@link #maxMemoriaBytes} no total: um PDF de 8 MB
   * que vira gigabytes falha aqui com mensagem clara, em vez de derrubar a JVM.
   */
  private void verificarDescompressao(PDDocument documento) throws IOException {
    long total = 0;
    byte[] buffer = new byte[64 * 1024];
    for (org.apache.pdfbox.cos.COSObject objeto :
        documento.getDocument().getXrefTable().keySet().stream()
            .map(chave -> documento.getDocument().getObjectFromPool(chave))
            .toList()) {
      if (!(objeto.getObject() instanceof org.apache.pdfbox.cos.COSStream stream)) {
        continue;
      }
      if (!soFlate(stream)) {
        continue; // imagens (DCT etc.) não são decodificadas na extração de texto
      }
      try (java.io.InputStream bruto = stream.createRawInputStream();
          java.util.zip.InflaterInputStream inflado =
              new java.util.zip.InflaterInputStream(bruto)) {
        int lidos;
        while ((lidos = inflado.read(buffer)) != -1) {
          total += lidos;
          if (total > maxMemoriaBytes) {
            throw new PdfDemasiadoGrandeException(
                "PDF descomprimido passa do limite de %d MB.".formatted(maxMemoriaBytes >> 20));
          }
        }
      } catch (java.util.zip.ZipException e) {
        // stream Flate corrompido: o PDFBox trata (ou falha) na extração; não é bomba
      }
    }
  }

  private static boolean soFlate(org.apache.pdfbox.cos.COSStream stream) {
    org.apache.pdfbox.cos.COSBase filtro = stream.getFilters();
    if (filtro == null) {
      return false;
    }
    if (filtro instanceof org.apache.pdfbox.cos.COSName nome) {
      return org.apache.pdfbox.cos.COSName.FLATE_DECODE.equals(nome);
    }
    if (filtro instanceof org.apache.pdfbox.cos.COSArray lista) {
      return lista.size() == 1
          && org.apache.pdfbox.cos.COSName.FLATE_DECODE.equals(lista.getObject(0));
    }
    return false;
  }
}
