package com.controlefinanceiro.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Answers.RETURNS_DEEP_STUBS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.categoria.Categoria;
import com.controlefinanceiro.categoria.CategoriaRepository;
import com.controlefinanceiro.empresa.EmpresaRepository;
import com.controlefinanceiro.importacao.MapeadorCategoria;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Categoria desativada não é proposta nem confirmada: o lançamento nela seria recusado. */
class CategoriaDaPropostaTest {

  private final CategoriaRepository repository = mock(CategoriaRepository.class);
  private final CategoriaDaProposta proposta =
      new CategoriaDaProposta(
          new MapeadorCategoria(repository),
          repository,
          mock(EmpresaRepository.class),
          mock(EntityManager.class, RETURNS_DEEP_STUBS));

  @Test
  @DisplayName("sugestão que casa com categoria desativada cai na 'Outros' ativa")
  void ignoraDesativada() {
    when(repository.findByEmpresaId(1L))
        .thenReturn(List.of(categoria(5L, "Lazer", false), categoria(6L, "Outros", true)));

    assertThat(proposta.resolver(1L, "Lazer", "SAIDA"))
        .isEqualTo(new CategoriaDaProposta.Resolvida(6L, "Outros", true));
    verify(repository, never()).save(any());
  }

  @Test
  @DisplayName("'Outros' desativada é reativada, em vez de criar outra com o mesmo nome")
  void reativaOutros() {
    Categoria outros = categoria(6L, "Outros", false);
    when(repository.findByEmpresaId(1L)).thenReturn(List.of(outros));

    assertThat(proposta.resolver(1L, "Lazer", "SAIDA").id()).isEqualTo(6L);
    assertThat(outros.isAtivo()).isTrue();
    verify(repository).save(outros);
  }

  @Test
  @DisplayName("pendência cuja categoria foi desativada precisa ser resolvida de novo")
  void desativadaNaoEValida() {
    Categoria lazer = categoria(5L, "Lazer", true);
    when(repository.findByIdAndEmpresaId(5L, 1L)).thenReturn(Optional.of(lazer));

    assertThat(proposta.valida(1L, 5L, "SAIDA")).isTrue();
    lazer.setAtivo(false);
    assertThat(proposta.valida(1L, 5L, "SAIDA")).isFalse();
  }

  private static Categoria categoria(Long id, String nome, boolean ativo) {
    Categoria c = new Categoria();
    c.setId(id);
    c.setNome(nome);
    c.setTipo("SAIDA");
    c.setAtivo(ativo);
    return c;
  }
}
