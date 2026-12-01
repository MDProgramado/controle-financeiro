package com.controlefinanceiro.usuario;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UsuarioRepository extends JpaRepository<Usuario, Long> {

  /**
   * {@code join fetch} na empresa: com {@code open-in-view=false}, a lazy association precisa estar
   * carregada na mesma consulta — o login lê {@code empresa.id} para a claim {@code empresa_id} do
   * JWT (key-link do plano).
   */
  @Query("select u from Usuario u left join fetch u.empresa where u.email = :email")
  Optional<Usuario> findByEmail(@Param("email") String email);

  @Query(
      "select u from Usuario u left join fetch u.empresa where u.id = :id and u.empresa.id ="
          + " :empresaId")
  Optional<Usuario> findByIdAndEmpresaId(@Param("id") Long id, @Param("empresaId") Long empresaId);

  @Query(
      "select u from Usuario u left join fetch u.empresa where u.empresa.id = :empresaId and"
          + " u.email = :email")
  Optional<Usuario> findByEmpresaIdAndEmail(
      @Param("empresaId") Long empresaId, @Param("email") String email);

  /**
   * Login: e-mail comparado sem diferença de maiúsculas (contas antigas podem ter sido gravadas com
   * maiúsculas, antes de o cadastro normalizar). Lista porque, em tese, duas contas podem diferir
   * só na caixa; quem chama escolhe.
   */
  @Query("select u from Usuario u left join fetch u.empresa where lower(u.email) = :email")
  List<Usuario> findByEmailSemCaixa(@Param("email") String emailMinusculo);

  /** Logout de verdade: invalida todos os JWT emitidos para o usuário. */
  @org.springframework.data.jpa.repository.Modifying
  @Query(
      "update Usuario u set u.tokenVersion = u.tokenVersion + 1 where u.id = :id"
          + " and u.empresa.id = :empresaId")
  int revogarTokens(@Param("id") Long id, @Param("empresaId") Long empresaId);

  Optional<Usuario> findByGoogleSub(String googleSub);

  @Query("select u from Usuario u left join fetch u.empresa where u.empresa.id = :empresaId")
  List<Usuario> findByEmpresaId(@Param("empresaId") Long empresaId);
}
