package com.controlefinanceiro.conta;

import com.controlefinanceiro.categoria.Categoria;
import com.controlefinanceiro.empresa.Empresa;
import com.controlefinanceiro.usuario.Usuario;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * Conta fixa (recorrente): todo mês gera uma conta a pagar com {@link
 * CalendarioRecorrente#ANTECEDENCIA_DIAS} dias de antecedência do vencimento. Tenant e dono vêm do
 * token (R3).
 */
@Entity
@Table(name = "conta_recorrente")
public class ContaRecorrente {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "empresa_id", nullable = false)
  private Empresa empresa;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "usuario_id", nullable = false)
  private Usuario usuario;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "categoria_id", nullable = false)
  private Categoria categoria;

  @Column(nullable = false, length = 200)
  private String descricao;

  @Column(nullable = false, precision = 14, scale = 2)
  private BigDecimal valor;

  @Column(name = "dia_vencimento", nullable = false)
  private int diaVencimento;

  @Column(nullable = false)
  private boolean ativo = true;

  /** Competência (1º dia do mês) da próxima conta a gerar. */
  @Column(name = "proxima_geracao", nullable = false)
  private LocalDate proximaGeracao;

  @Version
  @Column(nullable = false)
  private int versao;

  @Column(name = "criado_em", nullable = false, updatable = false)
  private OffsetDateTime criadoEm;

  @PrePersist
  void aoPersistir() {
    if (criadoEm == null) {
      criadoEm = OffsetDateTime.now();
    }
  }

  public Long getId() {
    return id;
  }

  public Empresa getEmpresa() {
    return empresa;
  }

  public void setEmpresa(Empresa empresa) {
    this.empresa = empresa;
  }

  public Usuario getUsuario() {
    return usuario;
  }

  public void setUsuario(Usuario usuario) {
    this.usuario = usuario;
  }

  public Categoria getCategoria() {
    return categoria;
  }

  public void setCategoria(Categoria categoria) {
    this.categoria = categoria;
  }

  public String getDescricao() {
    return descricao;
  }

  public void setDescricao(String descricao) {
    this.descricao = descricao;
  }

  public BigDecimal getValor() {
    return valor;
  }

  public void setValor(BigDecimal valor) {
    this.valor = valor;
  }

  public int getDiaVencimento() {
    return diaVencimento;
  }

  public void setDiaVencimento(int diaVencimento) {
    this.diaVencimento = diaVencimento;
  }

  public boolean isAtivo() {
    return ativo;
  }

  public void setAtivo(boolean ativo) {
    this.ativo = ativo;
  }

  public LocalDate getProximaGeracao() {
    return proximaGeracao;
  }

  public void setProximaGeracao(LocalDate proximaGeracao) {
    this.proximaGeracao = proximaGeracao;
  }
}
