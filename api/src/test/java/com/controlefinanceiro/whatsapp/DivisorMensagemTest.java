package com.controlefinanceiro.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DivisorMensagemTest {

  @Test
  @DisplayName("texto curto: uma parte, igual ao original")
  void curto() {
    assertThat(DivisorMensagem.dividir("Saldo de R$ 3.400,00."))
        .containsExactly("Saldo de R$ 3.400,00.");
    assertThat(DivisorMensagem.dividir(null)).containsExactly("");
  }

  @Test
  @DisplayName(
      "quebra em fim de parágrafo antes de fim de frase, e em fim de frase antes de espaço")
  void quebraNaturalmente() {
    String a = "a".repeat(30) + ".";
    String b = "Frase um. Frase dois que é curta.";

    List<String> porParagrafo = DivisorMensagem.dividir(a + "\n\n" + b, 50, 3);
    assertThat(porParagrafo).containsExactly(a, b);

    List<String> porFrase =
        DivisorMensagem.dividir("Primeira frase aqui. Segunda frase bem maior.", 30, 3);
    assertThat(porFrase).containsExactly("Primeira frase aqui.", "Segunda frase bem maior.");
  }

  @Test
  @DisplayName("no máximo 3 partes de até 4000; o que passa disso é cortado com '…'")
  void maximoTresPartes() {
    String texto = "Frase de exemplo com algumas palavras. ".repeat(400); // ~15.600

    List<String> partes = DivisorMensagem.dividir(texto);

    assertThat(partes).hasSize(3);
    assertThat(partes).allSatisfy(p -> assertThat(p.length()).isLessThanOrEqualTo(4000));
    assertThat(partes.get(2)).endsWith("…");
    assertThat(partes.get(0)).endsWith(".");
  }

  @Test
  @DisplayName("corte seco nunca parte um emoji (par surrogate) ao meio")
  void naoPartEmoji() {
    String texto = "x".repeat(9) + "😀" + "y".repeat(5); // 9 + emoji (2 chars) + 5

    List<String> partes = DivisorMensagem.dividir(texto, 10, 3);

    assertThat(partes).containsExactly("x".repeat(9), "😀" + "y".repeat(5));
    assertThat(partes)
        .noneMatch(p -> !p.isEmpty() && Character.isHighSurrogate(p.charAt(p.length() - 1)));
  }

  @Test
  @DisplayName("limite menor que 3 não faz sentido (laço infinito): recusa")
  void limiteMinimo() {
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> DivisorMensagem.dividir("abc", 2, 3))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("palavra sem espaço maior que o limite: corte seco, sem laço infinito")
  void semPontoDeQuebra() {
    // 35 caracteres sem espaço, limite 10: 10 + 10 e a terceira cortada com "…".
    List<String> partes = DivisorMensagem.dividir("x".repeat(35), 10, 3);

    assertThat(partes).hasSize(3);
    assertThat(partes).allSatisfy(p -> assertThat(p.length()).isLessThanOrEqualTo(10));
    assertThat(partes.get(2)).endsWith("…");
  }
}
