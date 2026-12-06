package com.controlefinanceiro.importacao;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Testes de unidade de {@link SanitizadorTexto} (sem banco, sem rede). */
class SanitizadorTextoTest {

  @Test
  @DisplayName("mascara CPF")
  void mascaraCpf() {
    String resultado = SanitizadorTexto.sanitizar("CPF 123.456.789-00");
    assertThat(resultado).isEqualTo("CPF ***.***.***-**");
  }

  @Test
  @DisplayName("mascara CNPJ")
  void mascaraCnpj() {
    String resultado = SanitizadorTexto.sanitizar("CNPJ 11.222.333/0001-44");
    assertThat(resultado).isEqualTo("CNPJ **.***.***/****-**");
  }

  @Test
  @DisplayName("mascara numero de cartao mantendo quatro ultimos digitos")
  void mascaraCartaoMantendoUltimosQuatroDigitos() {
    String resultado = SanitizadorTexto.sanitizar("cartão 4532015112830366");
    assertThat(resultado).contains("0366");
    assertThat(resultado).doesNotContain("45320151128303");
  }

  @Test
  @DisplayName("texto sem dados sensíveis permanece inalterado")
  void textoSemDadosSensiveisPermaneceInalterado() {
    String entrada = "Supermercado X - compra no cartão";
    assertThat(SanitizadorTexto.sanitizar(entrada)).isEqualTo(entrada);
  }

  @Test
  @DisplayName("texto nulo retorna nulo")
  void textoNuloRetornaNulo() {
    assertThat(SanitizadorTexto.sanitizar(null)).isNull();
  }

  @Test
  @DisplayName("falha em qualquer máscara remove o texto em vez de devolver dado sensível")
  void falhaNaMascaraNaoDevolveTextoOriginal() {
    String resultado =
        SanitizadorTexto.sanitizar(
            "CPF 123.456.789-00",
            texto -> {
              throw new IllegalStateException("regex quebrada");
            },
            texto -> texto,
            texto -> texto);

    assertThat(resultado).isEqualTo("[dados removidos]");
    assertThat(resultado).doesNotContain("123.456.789-00");
  }

  @Test
  @DisplayName("CPF e cartão na mesma frase são mascarados")
  void cpfECartaoNaMesmaFraseSaoMascarados() {
    String resultado =
        SanitizadorTexto.sanitizar("João CPF 999.888.777-66 cartão 1234567890123456");
    assertThat(resultado).contains("***.***.***-**");
    assertThat(resultado).contains("3456");
    assertThat(resultado).doesNotContain("999.888.777-66");
    assertThat(resultado).doesNotContain("1234567890123456");
  }

  @ParameterizedTest
  @DisplayName("mascara CPF sem pontuação com dígito verificador válido")
  @ValueSource(
      strings = {
        "52998224725",
        "CPF:52998224725",
        "CPF52998224725",
        "extrato-52998224725.pdf",
        "extrato_52998224725.pdf",
        "PIX JOAO 529982247-25"
      })
  void mascaraCpfCru(String entrada) {
    assertThat(SanitizadorTexto.sanitizar(entrada))
        .contains("***.***.***-**")
        .doesNotContain("529982247");
  }

  @ParameterizedTest
  @DisplayName("mascara CNPJ sem pontuação com dígito verificador válido")
  @ValueSource(strings = {"11222333000181", "CNPJ 11222333000181 LTDA", "nf_11222333000181.pdf"})
  void mascaraCnpjCru(String entrada) {
    assertThat(SanitizadorTexto.sanitizar(entrada))
        .contains("**.***.***/****-**")
        .doesNotContain("11222333");
  }

  @ParameterizedTest
  @DisplayName("números que não são documento sobrevivem")
  @ValueSource(
      strings = {
        "id 52998224726", // dígito verificador inválido
        "id 00000000000",
        "id 11111111111",
        "valor 52998224725,00",
        "valor 52998224725.50",
        "1.234.567,89",
        "TX52998224725",
        "3f2a-52998224725a",
        "529982247251122233300018152998224725", // corrida longa de dígitos
        "23793381286000782713695000063305984410000026000", // boleto de 47 dígitos
        "23793.38128 60007.827136 95000.063305 9 84410000026000",
        "34191.79001 01043.510047 91020.150008 5 11222333000181", // o fim é um CNPJ válido
        "84670000001-7 43590024020-9 02405000243-5 84221010811-9",
        "2026-12-01 2026-12-02 2026-12-03",
        "2026-12-01 - 2026-12-31",
        "10-12-2026 11-12-2026 12-12-2026"
      })
  void numerosQueNaoSaoDocumentoSobrevivem(String entrada) {
    assertThat(SanitizadorTexto.sanitizar(entrada)).isEqualTo(entrada);
  }

  @Test
  @DisplayName("data ao lado do cartão sobrevive e o cartão é mascarado")
  void dataAoLadoDoCartao() {
    assertThat(SanitizadorTexto.sanitizar("2026-12-01 4532015112830366"))
        .startsWith("2026-12-01 ")
        .endsWith("0366")
        .doesNotContain("4532015112830366");
    assertThat(SanitizadorTexto.sanitizar("4532-0151-1283-0366 2026-12-01"))
        .doesNotContain("4532-0151")
        .endsWith("0366 2026-12-01");
  }
}
