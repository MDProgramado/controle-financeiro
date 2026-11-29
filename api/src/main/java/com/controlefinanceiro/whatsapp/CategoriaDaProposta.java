package com.controlefinanceiro.whatsapp;

import com.controlefinanceiro.categoria.Categoria;
import com.controlefinanceiro.categoria.CategoriaRepository;
import com.controlefinanceiro.empresa.EmpresaRepository;
import com.controlefinanceiro.importacao.MapeadorCategoria;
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

  private final MapeadorCategoria mapeador;
  private final CategoriaRepository categoriaRepository;
  private final EmpresaRepository empresaRepository;

  public CategoriaDaProposta(
      MapeadorCategoria mapeador,
      CategoriaRepository categoriaRepository,
      EmpresaRepository empresaRepository) {
    this.mapeador = mapeador;
    this.categoriaRepository = categoriaRepository;
    this.empresaRepository = empresaRepository;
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
   * @param tipo ENTRADA ou SAIDA
   */
  @Transactional
  public Resolvida resolver(Long empresaId, String sugerida, String tipo) {
    MapeadorCategoria.ResultadoMapeamento r = mapeador.mapear(sugerida, tipo, empresaId);
    if (r.categoriaId() != null) {
      return new Resolvida(r.categoriaId(), r.categoriaNome(), r.necessitaRevisao());
    }
    // Nem a categoria "Outros" do tipo existe (empresa criada antes das categorias padrão).
    Categoria outros = new Categoria();
    outros.setEmpresa(empresaRepository.getReferenceById(empresaId));
    outros.setNome(r.categoriaNome());
    outros.setTipo("ENTRADA".equals(tipo) ? "ENTRADA" : "SAIDA");
    outros.setPessoal(false);
    outros.setAtivo(true);
    outros = categoriaRepository.save(outros);
    LOG.info("Categoria '{}' criada para a empresa {} (WhatsApp)", outros.getNome(), empresaId);
    return new Resolvida(outros.getId(), outros.getNome(), true);
  }
}
