package com.controlefinanceiro.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import com.controlefinanceiro.empresa.Empresa;
import com.controlefinanceiro.usuario.Usuario;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** O {@code from} da Meta vem só com dígitos e, no Brasil, pode vir sem o 9 depois do DDD. */
class NumeroWhatsappTest {

  @Test
  @DisplayName("celular do Brasil com o 9: forma original e forma sem o 9")
  void brasilComNove() {
    assertThat(NumeroWhatsapp.candidatos("5571999888777"))
        .containsExactly("+5571999888777", "+557199888777");
  }

  @Test
  @DisplayName("celular do Brasil sem o 9 (como a Meta manda para números antigos): acrescenta o 9")
  void brasilSemNove() {
    assertThat(NumeroWhatsapp.candidatos("557199888777"))
        .containsExactly("+557199888777", "+5571999888777");
  }

  @Test
  @DisplayName("aceita '+', espaços e traços; número de fora do Brasil só ganha o '+'")
  void formatosEOutrosPaises() {
    assertThat(NumeroWhatsapp.candidatos("+55 71 99988-8777"))
        .containsExactly("+5571999888777", "+557199888777");
    assertThat(NumeroWhatsapp.candidatos("14155552671")).containsExactly("+14155552671");
    // 55 + DDD + 9 dígitos que não começam com 9 (fixo): não inventa variação.
    assertThat(NumeroWhatsapp.candidatos("5571399888777")).containsExactly("+5571399888777");
  }

  @Test
  @DisplayName(
      "telefone fixo (assinante começando com 2 a 5) não ganha nem perde o 9: não pode casar o"
          + " celular de outra pessoa")
  void fixoNaoGeraVariante() {
    // Fixo de 8 dígitos (3xxx-xxxx): acrescentar o 9 viraria um celular que pode ser de outro.
    assertThat(NumeroWhatsapp.candidatos("551133334444")).containsExactly("+551133334444");
    // Celular 9 3xxx-xxxx (faixa nova, que nunca existiu sem o 9): tirar o 9 viraria um fixo.
    assertThat(NumeroWhatsapp.candidatos("5511933334444")).containsExactly("+5511933334444");
    // Faixa móvel antiga (6 a 9 depois do 9): é a única em que a Meta omite o 9.
    assertThat(NumeroWhatsapp.candidatos("551188887777"))
        .containsExactly("+551188887777", "+5511988887777");
    assertThat(NumeroWhatsapp.candidatos("5511966665555"))
        .containsExactly("+5511966665555", "+551166665555");
  }

  @Test
  @DisplayName("vazio ou sem dígitos: nenhum candidato")
  void vazio() {
    assertThat(NumeroWhatsapp.candidatos(null)).isEmpty();
    assertThat(NumeroWhatsapp.candidatos("  ")).isEmpty();
    assertThat(NumeroWhatsapp.candidatos("abc")).isEmpty();
  }

  @Test
  @DisplayName("mais de um telefone: prefere o verificado e ativo; se continuar ambíguo, nenhum")
  void escolha() {
    UsuarioTelefone verificado = telefone(1L, true, true);
    UsuarioTelefone naoVerificado = telefone(2L, false, true);
    UsuarioTelefone inativo = telefone(3L, true, false);
    UsuarioTelefone outroVerificado = telefone(4L, true, true);

    assertThat(NumeroWhatsapp.escolher(List.of(), "5571999888777")).isEmpty();
    assertThat(NumeroWhatsapp.escolher(List.of(naoVerificado), "5571999888777"))
        .contains(naoVerificado);
    assertThat(
            NumeroWhatsapp.escolher(List.of(naoVerificado, verificado, inativo), "5571999888777"))
        .contains(verificado);
    assertThat(NumeroWhatsapp.escolher(List.of(verificado, outroVerificado), "5571999888777"))
        .isEmpty();
  }

  private static UsuarioTelefone telefone(Long id, boolean verificado, boolean ativo) {
    Empresa empresa = new Empresa();
    empresa.setId(1L);
    Usuario usuario = new Usuario();
    usuario.setId(id);
    usuario.setEmpresa(empresa);
    UsuarioTelefone t = new UsuarioTelefone();
    t.setId(id);
    t.setUsuario(usuario);
    t.setEmpresa(empresa);
    t.setAtivo(ativo);
    t.setVerificadoEm(verificado ? OffsetDateTime.now() : null);
    return t;
  }
}
