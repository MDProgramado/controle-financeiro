package com.controlefinanceiro.whatsapp;

import com.controlefinanceiro.categoria.Categoria;
import com.controlefinanceiro.categoria.CategoriaRepository;
import com.controlefinanceiro.empresa.EmpresaRepository;
import com.controlefinanceiro.importacao.MapeadorCategoria;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Categoria real de uma proposta de lançamento do WhatsApp, resolvida na PROPOSTA (não na
 * confirmação) com o mesmo {@link MapeadorCategoria} da importação de PDF: nome exato, sinônimo e
 * contenção, no tipo certo. Sem correspondência, a categoria "Outros" do tipo ("Outros" na saída,
 * "Outras receitas" na entrada), criada se a empresa não tiver. Assim a confirmação nunca mais
 * termina em "informe uma categoria válida".
 */
@Component
public class CategoriaDaProposta {

  private static final Logger LOG = LoggerFactory.getLogger(CategoriaDaProposta.class);

  /** Primeira chave do advisory lock (a segunda é a empresa): criação da categoria "Outros". */
  private static final int LOCK_CATEGORIA_FALLBACK = 7301;

  private final MapeadorCategoria mapeador;
  private final CategoriaRepository categoriaRepository;
  private final EmpresaRepository empresaRepository;
  private final EntityManager entityManager;

  public CategoriaDaProposta(
      MapeadorCategoria mapeador,
      CategoriaRepository categoriaRepository,
      EmpresaRepository empresaRepository,
      EntityManager entityManager) {
    this.mapeador = mapeador;
    this.categoriaRepository = categoriaRepository;
    this.empresaRepository = empresaRepository;
    this.entityManager = entityManager;
  }

  /**
   * @param id categoria real do tenant
   * @param nome nome da categoria real
   * @param semCorrespondencia true quando a sugerida não casou e caiu na "Outros" do tipo
   */
  public record Resolvida(Long id, String nome, boolean semCorrespondencia) {}

  /**
   * @param empresaId tenant do telefone (R3)
   * @param sugerida categoria sugerida pela IA (texto livre, pode ser nula)
   * @param tipo ENTRADA ou SAIDA (RECEITA é tratada como ENTRADA, como no mapeador)
   */
  @Transactional
  public Resolvida resolver(Long empresaId, String sugerida, String tipo) {
    MapeadorCategoria.ResultadoMapeamento r = mapeador.mapear(sugerida, tipo, ativas(empresaId));
    if (r.categoriaId() != null) {
      return new Resolvida(r.categoriaId(), r.categoriaNome(), r.necessitaRevisao());
    }
    // Nem a categoria "Outros" do tipo existe (empresa criada antes das categorias padrão).
    // Lock por empresa até o fim da transação: duas mensagens ao mesmo tempo não criam duas.
    entityManager
        .createNativeQuery("SELECT pg_advisory_xact_lock(:chave, :empresa)")
        .setParameter("chave", LOCK_CATEGORIA_FALLBACK)
        .setParameter("empresa", empresaId.intValue())
        .getSingleResult();
    // Outra transação pode ter acabado de criar.
    r = mapeador.mapear(sugerida, tipo, ativas(empresaId));
    if (r.categoriaId() != null) {
      return new Resolvida(r.categoriaId(), r.categoriaNome(), true);
    }
    // Existe, mas desativada: reativa. Criar outra igual violaria a unicidade do nome, e lançar
    // na desativada é recusado.
    String nomeOutros = r.categoriaNome();
    Categoria desativada =
        categoriaRepository.findByEmpresaId(empresaId).stream()
            .filter(c -> !c.isAtivo() && tipoDaCategoria(tipo).equals(c.getTipo()))
            .filter(c -> nomeOutros.equalsIgnoreCase(c.getNome()))
            .findFirst()
            .orElse(null);
    if (desativada != null) {
      desativada.setAtivo(true);
      categoriaRepository.save(desativada);
      LOG.info("Categoria padrão reativada para a empresa {} (WhatsApp)", empresaId);
      return new Resolvida(desativada.getId(), desativada.getNome(), true);
    }
    Categoria outros = new Categoria();
    outros.setEmpresa(empresaRepository.getReferenceById(empresaId));
    outros.setNome(r.categoriaNome());
    outros.setTipo(tipoDaCategoria(tipo));
    outros.setPessoal(false);
    outros.setAtivo(true);
    outros = categoriaRepository.save(outros);
    LOG.info("Categoria '{}' criada para a empresa {} (WhatsApp)", outros.getNome(), empresaId);
    return new Resolvida(outros.getId(), outros.getNome(), true);
  }

  private List<Categoria> ativas(Long empresaId) {
    return categoriaRepository.findByEmpresaId(empresaId).stream()
        .filter(Categoria::isAtivo)
        .toList();
  }

  /** A categoria ainda existe nesta empresa, está ativa e é do tipo do lançamento? */
  @Transactional(readOnly = true)
  public boolean valida(Long empresaId, Long categoriaId, String tipo) {
    return categoriaRepository
        .findByIdAndEmpresaId(categoriaId, empresaId)
        .filter(Categoria::isAtivo)
        .filter(c -> tipoDaCategoria(tipo).equals(c.getTipo()))
        .isPresent();
  }

  private static String tipoDaCategoria(String tipo) {
    return "ENTRADA".equals(tipo) || "RECEITA".equals(tipo) ? "ENTRADA" : "SAIDA";
  }
}
