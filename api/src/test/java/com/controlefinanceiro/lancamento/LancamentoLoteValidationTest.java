package com.controlefinanceiro.lancamento;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.controlefinanceiro.categoria.Categoria;
import com.controlefinanceiro.categoria.CategoriaRepository;
import com.controlefinanceiro.common.LinhaInvalidaException;
import com.controlefinanceiro.empresa.Empresa;
import com.controlefinanceiro.usuario.Usuario;
import com.controlefinanceiro.usuario.UsuarioRepository;
import jakarta.persistence.EntityManager;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

class LancamentoLoteValidationTest {

  private LancamentoRepository lancamentos;
  private LancamentoService service;
  private Validator validator;
  private CategoriaRepository categorias;
  private UsuarioRepository usuarios;
  private Categoria categoria;

  @BeforeEach
  void setup() {
    LocalValidatorFactoryBean fabrica = new LocalValidatorFactoryBean();
    fabrica.afterPropertiesSet();
    validator = fabrica;

    lancamentos = mock(LancamentoRepository.class);
    categorias = mock(CategoriaRepository.class);
    usuarios = mock(UsuarioRepository.class);
    EntityManager entityManager = mock(EntityManager.class);

    categoria = new Categoria();
    categoria.setId(9L);
    categoria.setNome("Alimentação");
    categoria.setTipo("SAIDA");
    categoria.setAtivo(true);
    when(categorias.findByIdAndEmpresaId(9L, 1L)).thenReturn(Optional.of(categoria));

    Usuario usuario = new Usuario();
    usuario.setId(7L);
    when(usuarios.findByIdAndEmpresaId(7L, 1L)).thenReturn(Optional.of(usuario));
    when(entityManager.getReference(any(), any())).thenReturn(new Empresa());
    when(lancamentos.save(any(Lancamento.class))).thenAnswer(inv -> inv.getArgument(0));

    service = new LancamentoService(lancamentos, categorias, usuarios, entityManager);
  }

  @Test
  @DisplayName("linha do lote replica as constraints do LancamentoRequest e cascateia")
  void constraintsDaLinha() {
    LancamentoLoteRequest.LancamentoLinha linha =
        new LancamentoLoteRequest.LancamentoLinha(null, null, null, null, null);

    assertThat(validator.validate(linha)).hasSize(4);
    assertThat(validator.validate(new LancamentoLoteRequest(List.of(linha)))).hasSize(4);
  }

  @Test
  @DisplayName("valor nulo na linha 2 gera mensagem estável com índice")
  void valorNuloComIndice() {
    LancamentoLoteRequest lote =
        new LancamentoLoteRequest(
            List.of(
                linha(new BigDecimal("10.00"), "SAIDA", LocalDate.of(2026, 11, 1)),
                linha(null, "SAIDA", LocalDate.of(2026, 11, 2))));

    LinhaInvalidaException erro =
        org.assertj.core.api.Assertions.catchThrowableOfType(
            LinhaInvalidaException.class, () -> service.processarLote(1L, 7L, lote));
    assertThat(erro.getIndiceLinha()).isEqualTo(1);
    assertThat(erro).hasMessageContaining("valor é obrigatório");
  }

  @Test
  @DisplayName("tipo nulo na linha gera mensagem estável com índice")
  void tipoNuloComIndice() {
    LancamentoLoteRequest lote =
        new LancamentoLoteRequest(
            List.of(linha(new BigDecimal("10.00"), null, LocalDate.of(2026, 11, 1))));

    LinhaInvalidaException erro =
        org.assertj.core.api.Assertions.catchThrowableOfType(
            LinhaInvalidaException.class, () -> service.processarLote(1L, 7L, lote));
    assertThat(erro.getIndiceLinha()).isEqualTo(0);
    assertThat(erro).hasMessageContaining("tipo é obrigatório");
  }

  @Test
  @DisplayName("data nula na linha gera mensagem estável com índice")
  void dataNulaComIndice() {
    LancamentoLoteRequest lote =
        new LancamentoLoteRequest(List.of(linha(new BigDecimal("10.00"), "SAIDA", null)));

    LinhaInvalidaException erro =
        org.assertj.core.api.Assertions.catchThrowableOfType(
            LinhaInvalidaException.class, () -> service.processarLote(1L, 7L, lote));
    assertThat(erro.getIndiceLinha()).isEqualTo(0);
    assertThat(erro).hasMessageContaining("data é obrigatória");
  }

  @Test
  @DisplayName("categoria incompatível com o tipo continua explicando o motivo na linha")
  void categoriaIncompativelComIndice() {
    LinhaInvalidaException erro =
        org.assertj.core.api.Assertions.catchThrowableOfType(
            LinhaInvalidaException.class,
            () ->
                service.processarLote(
                    1L,
                    7L,
                    new LancamentoLoteRequest(
                        List.of(
                            linha(
                                new BigDecimal("10.00"), "ENTRADA", LocalDate.of(2026, 11, 1))))));
    assertThat(erro.getIndiceLinha()).isZero();
    assertThat(erro).hasMessageContaining("incompatível");
  }

  @Test
  @DisplayName("lote busca usuário e categoria uma vez só, não por linha")
  void loteSemConsultaPorLinha() {
    LancamentoLoteRequest.LancamentoLinha linha =
        linha(new BigDecimal("10.00"), "SAIDA", LocalDate.of(2026, 11, 1));

    assertThat(
            service.processarLote(
                1L, 7L, new LancamentoLoteRequest(java.util.Collections.nCopies(30, linha))))
        .hasSize(30);

    org.mockito.Mockito.verify(categorias).findByIdAndEmpresaId(9L, 1L);
    org.mockito.Mockito.verify(usuarios).findByIdAndEmpresaId(7L, 1L);
  }

  @Test
  @DisplayName("categoria desativada recusa a linha, com o índice e o motivo")
  void categoriaDesativadaComIndice() {
    categoria.setAtivo(false);

    LinhaInvalidaException erro =
        org.assertj.core.api.Assertions.catchThrowableOfType(
            LinhaInvalidaException.class,
            () ->
                service.processarLote(
                    1L,
                    7L,
                    new LancamentoLoteRequest(
                        List.of(
                            linha(new BigDecimal("10.00"), "SAIDA", LocalDate.of(2026, 11, 1))))));
    assertThat(erro.getIndiceLinha()).isZero();
    assertThat(erro).hasMessageContaining("desativada");
  }

  @Test
  @DisplayName("erro do banco na linha vira mensagem genérica, com o índice")
  void erroInternoNaLinhaNaoVaza() {
    when(lancamentos.save(any(Lancamento.class)))
        .thenThrow(
            new org.springframework.dao.DataIntegrityViolationException(
                "duplicate key Key (email)=(joao@exemplo.com)"));

    LinhaInvalidaException erro =
        org.assertj.core.api.Assertions.catchThrowableOfType(
            LinhaInvalidaException.class,
            () ->
                service.processarLote(
                    1L,
                    7L,
                    new LancamentoLoteRequest(
                        List.of(
                            linha(new BigDecimal("10.00"), "SAIDA", LocalDate.of(2026, 11, 1))))));
    assertThat(erro.getIndiceLinha()).isZero();
    assertThat(erro.getMessage()).isEqualTo("Linha 0 inválida: não foi possível gravar esta linha");
  }

  @Test
  @DisplayName("descrição acima de 200, lote acima de 500 e e-mail de convite acima de 160 falham")
  void limitesDeTamanho() {
    LocalDate data = LocalDate.of(2026, 11, 1);
    BigDecimal valor = new BigDecimal("10.00");
    assertThat(validator.validate(new LancamentoRequest(9L, "SAIDA", valor, data, "a".repeat(200))))
        .isEmpty();
    assertThat(validator.validate(new LancamentoRequest(9L, "SAIDA", valor, data, "a".repeat(201))))
        .hasSize(1);
    assertThat(
            validator.validate(
                new LancamentoLoteRequest(
                    List.of(
                        new LancamentoLoteRequest.LancamentoLinha(
                            9L, "SAIDA", valor, data, "a".repeat(201))))))
        .hasSize(1);
    LancamentoLoteRequest.LancamentoLinha ok = linha(valor, "SAIDA", data);
    assertThat(
            validator.validate(new LancamentoLoteRequest(java.util.Collections.nCopies(500, ok))))
        .isEmpty();
    assertThat(
            validator.validate(new LancamentoLoteRequest(java.util.Collections.nCopies(501, ok))))
        .extracting(v -> v.getMessage())
        .containsExactly("Limite de 500 linhas excedido para lote de lançamentos");

    String dominio = "@" + (("b".repeat(50) + ".").repeat(3)) + "com";
    String email = "a" + dominio; // 158 caracteres
    assertThat(
            validator.validate(
                new com.controlefinanceiro.usuario.ConviteRequest("aa" + email, "USER")))
        .isEmpty();
    assertThat(
            validator.validate(
                new com.controlefinanceiro.usuario.ConviteRequest("aaa" + email, "USER")))
        .hasSize(1);
  }

  private static LancamentoLoteRequest.LancamentoLinha linha(
      BigDecimal valor, String tipo, LocalDate data) {
    return new LancamentoLoteRequest.LancamentoLinha(9L, tipo, valor, data, "teste");
  }
}
