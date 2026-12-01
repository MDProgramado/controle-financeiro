package com.controlefinanceiro.auth;

import com.controlefinanceiro.common.CredenciaisInvalidasException;
import com.controlefinanceiro.usuario.Usuario;
import com.controlefinanceiro.usuario.UsuarioRepository;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Login (AUTH-01/02): BCrypt check + emissão do JWT. Os TRÊS casos de falha — e-mail inexistente,
 * senha não casa, usuário desativado — lançam a MESMA {@link CredenciaisInvalidasException} com
 * mensagem genérica (D-05 anti-enumeração, T-2-01).
 *
 * <ul>
 *   <li>O e-mail é normalizado (trim + minúsculas), como no cadastro: teclado de celular que
 *       capitaliza "Maria@..." não impede o login.
 *   <li>E-mail inexistente também roda o BCrypt (contra um hash fixo): o tempo de resposta não
 *       revela quem tem conta.
 *   <li>Força bruta: {@link LimiteLoginService} (por e-mail; o limite por IP fica no BFF).
 * </ul>
 */
@Service
public class AuthService {

  private final UsuarioRepository usuarioRepository;
  private final PasswordEncoder passwordEncoder;
  private final JwtService jwtService;
  private final LimiteLoginService limiteLogin;

  /** Hash de uma senha aleatória, só para gastar o mesmo tempo quando o e-mail não existe. */
  private final String hashFicticio;

  public AuthService(
      UsuarioRepository usuarioRepository,
      PasswordEncoder passwordEncoder,
      JwtService jwtService,
      LimiteLoginService limiteLogin) {
    this.usuarioRepository = usuarioRepository;
    this.passwordEncoder = passwordEncoder;
    this.jwtService = jwtService;
    this.limiteLogin = limiteLogin;
    this.hashFicticio = passwordEncoder.encode(UUID.randomUUID().toString());
  }

  public LoginResponse login(LoginRequest request) {
    String email = normalizar(request.email());
    limiteLogin.reservarTentativa(email);

    Usuario usuario = escolher(usuarioRepository.findByEmailSemCaixa(email), request.email());
    boolean senhaConfere =
        passwordEncoder.matches(
            request.senha(), usuario == null ? hashFicticio : usuario.getSenhaHash());

    if (usuario == null || !usuario.isAtivo() || !senhaConfere) {
      throw new CredenciaisInvalidasException(); // a tentativa reservada fica contando
    }
    limiteLogin.registrarSucesso(email);
    return new LoginResponse(jwtService.gerarToken(usuario));
  }

  /**
   * Logout de verdade: incrementa o {@code token_version}, então o JWT atual (e qualquer cópia
   * roubada) deixa de valer na hora, em vez de durar até expirar.
   */
  @Transactional
  public void logout(Long empresaId, Long usuarioId) {
    if (empresaId == null || usuarioId == null) {
      return;
    }
    usuarioRepository.revogarTokens(usuarioId, empresaId);
  }

  /** Duas contas que diferem só na caixa: vale a digitada exatamente; senão, a primeira. */
  private static Usuario escolher(List<Usuario> contas, String digitado) {
    if (contas.isEmpty()) {
      return null;
    }
    String exato = digitado == null ? "" : digitado.trim();
    return contas.stream()
        .filter(u -> u.getEmail().equals(exato))
        .findFirst()
        .orElse(contas.get(0));
  }

  static String normalizar(String email) {
    return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
  }
}
