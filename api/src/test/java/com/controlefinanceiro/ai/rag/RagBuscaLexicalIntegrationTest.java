package com.controlefinanceiro.ai.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Busca lexical do RAG no Postgres real (dicionário 'portuguese'): OR entre os termos relevantes,
 * ordenado por ts_rank. Com o AND do {@code websearch_to_tsquery}, uma pergunta em linguagem
 * natural só achava trecho que tivesse TODOS os termos (quase nunca).
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("it")
class RagBuscaLexicalIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  @Autowired private RagChunkRepository repository;
  @Autowired private JdbcTemplate jdbc;

  private static RagChunk chunk(String id, String titulo, String texto) {
    float[] vetor = new float[1536];
    Arrays.fill(vetor, 0.01f);
    return new RagChunk(
        id,
        id.substring(0, id.indexOf("::")),
        titulo,
        "Órgão",
        "normativo",
        "basico",
        "[]",
        "domínio público",
        "https://exemplo",
        "compilado",
        "teste",
        "pt-BR",
        "teste.txt",
        texto.length(),
        texto,
        vetor);
  }

  @BeforeEach
  void semear() {
    jdbc.update("DELETE FROM rag_chunk");
    repository.upsert(
        List.of(
            chunk(
                "03-cdc::00754",
                "Código de Defesa do Consumidor",
                "Parágrafo único. Se o consumidor exercitar o direito de arrependimento previsto"
                    + " neste artigo, os valores eventualmente pagos serão devolvidos."),
            chunk(
                "03-cdc::00753",
                "Código de Defesa do Consumidor",
                "Art. 49. O consumidor pode desistir do contrato, no prazo de 7 dias, sempre que a"
                    + " contratação de fornecimento de produtos ocorrer fora do estabelecimento"
                    + " comercial, especialmente por telefone ou a domicílio."),
            chunk(
                "10-clason::00001",
                "O homem mais rico da Babilônia",
                "Uma parte de tudo que você ganha é sua para guardar.")));
  }

  @Test
  @DisplayName(
      "pergunta em linguagem natural acha o trecho com PARTE dos termos (OR), o mais relevante"
          + " primeiro")
  void orEntreOsTermos() {
    List<RagTrecho> r =
        repository.buscarPorTexto(
            "quais são meus direitos se eu me arrepender de uma compra feita pela internet?", 5);

    assertThat(r).extracting(RagTrecho::chunkId).first().isEqualTo("03-cdc::00754");
    assertThat(r).extracting(RagTrecho::chunkId).doesNotContain("10-clason::00001");
  }

  @Test
  @DisplayName("ts_rank: trecho com mais termos da pergunta vem antes")
  void ordenaPorRank() {
    List<RagTrecho> r = repository.buscarPorTexto("consumidor desistir contrato prazo", 5);

    assertThat(r).extracting(RagTrecho::chunkId).first().isEqualTo("03-cdc::00753");
  }

  @Test
  @DisplayName("só stopwords ou pontuação: lista vazia, sem erro de sintaxe do tsquery")
  void soStopwords() {
    // "é" NÃO é stopword no dicionário 'portuguese' do Postgres; estas são.
    assertThat(repository.buscarPorTexto("o que de para com?", 5)).isEmpty();
    assertThat(repository.buscarPorTexto("!!! & | ( ) :*", 5)).isEmpty();
    assertThat(repository.buscarPorTexto("", 5)).isEmpty();
  }
}
