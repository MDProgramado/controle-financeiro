package com.controlefinanceiro.whatsapp;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Repositório de {@link UsuarioTelefone}. Busca por número E.164 (identifica o remetente no
 * webhook) e por empresa (tenant).
 */
@Repository
public interface UsuarioTelefoneRepository extends JpaRepository<UsuarioTelefone, Long> {

  Optional<UsuarioTelefone> findByNumeroE164(String numeroE164);

  @EntityGraph(attributePaths = {"usuario", "usuario.empresa", "empresa"})
  Optional<UsuarioTelefone> findComIdentidadeByNumeroE164(String numeroE164);

  @EntityGraph(attributePaths = {"usuario", "usuario.empresa", "empresa"})
  List<UsuarioTelefone> findComIdentidadeByNumeroE164In(Collection<String> numerosE164);

  /**
   * Telefone do remetente do webhook ({@code from} da Meta, só dígitos, com ou sem o 9 do celular
   * brasileiro): busca todas as formas de {@link NumeroWhatsapp#candidatos} e escolhe por {@link
   * NumeroWhatsapp#escolher}.
   */
  default Optional<UsuarioTelefone> buscarRemetente(String from) {
    List<String> candidatos = NumeroWhatsapp.candidatos(from);
    if (candidatos.isEmpty()) {
      return Optional.empty();
    }
    return NumeroWhatsapp.escolher(findComIdentidadeByNumeroE164In(candidatos), from);
  }

  Optional<UsuarioTelefone> findFirstByUsuarioIdAndAtivoTrue(Long usuarioId);

  @Query("select t from UsuarioTelefone t where t.empresa.id = :empresaId and t.ativo = true")
  java.util.List<UsuarioTelefone> findByEmpresaIdAndAtivoTrue(@Param("empresaId") Long empresaId);
}
