package com.controlefinanceiro.auth;

import com.controlefinanceiro.common.TenantContext;
import com.controlefinanceiro.common.UsuarioContext;
import com.controlefinanceiro.usuario.ConviteService;
import com.controlefinanceiro.usuario.TenantOnboardingService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * POST /api/auth/login — público (SecurityConfig). Controller só valida formato e delega ao {@link
 * AuthService} (PLAN §3.3); nunca contém regra de negócio nem lê tenant (R3).
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

  private final AuthService authService;
  private final TenantOnboardingService tenantOnboardingService;
  private final ConviteService conviteService;
  private final GoogleAuthService googleAuthService;
  private final boolean registroComSenha;

  public AuthController(
      AuthService authService,
      TenantOnboardingService tenantOnboardingService,
      ConviteService conviteService,
      GoogleAuthService googleAuthService,
      @Value("${auth.registro-com-senha.habilitado:false}") boolean registroComSenha) {
    this.authService = authService;
    this.tenantOnboardingService = tenantOnboardingService;
    this.conviteService = conviteService;
    this.googleAuthService = googleAuthService;
    this.registroComSenha = registroComSenha;
  }

  @PostMapping("/login")
  public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
    return ResponseEntity.ok(authService.login(request));
  }

  /**
   * Cadastro com senha, sem confirmação de e-mail. Desligado por padrão ({@code
   * AUTH_REGISTRO_COM_SENHA}): a web não usa (o cadastro é pelo Google) e, aberto, ele permitia
   * criar conta com o e-mail de outra pessoa antes dela (o dono chegava depois pelo Google e caía
   * numa conta que o atacante controlava).
   */
  @PostMapping("/registro")
  public ResponseEntity<TokenResponse> registro(@Valid @RequestBody RegistroRequest request) {
    exigirCadastroComSenha();
    return ResponseEntity.ok(
        tenantOnboardingService.onboarding(
            request.empresaNome(), request.nome(), request.email(), request.senha()));
  }

  /** Fase 4 (D-01): delega validação e autenticação ao serviço; devolve somente o JWT próprio. */
  @PostMapping("/google")
  public ResponseEntity<TokenResponse> google(@Valid @RequestBody GoogleRequest request) {
    return ResponseEntity.ok(googleAuthService.autenticarComToken(request));
  }

  private void exigirCadastroComSenha() {
    if (!registroComSenha) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
  }

  /**
   * Encerra a sessão revogando o token (não só apagando o cookie). Vale para todos os dispositivos
   * do usuário: o {@code token_version} é um só.
   */
  @PostMapping("/logout")
  public ResponseEntity<Void> logout() {
    authService.logout(TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId());
    return ResponseEntity.noContent().build();
  }

  /**
   * Aceitar convite com senha: mesma flag do cadastro com senha. Aberto, quem tem o token (o
   * próprio ADMIN que convidou) criava a conta com senha antes do dono do e-mail, que depois caía
   * nela pelo Google. A web aceita convite só pelo Google.
   */
  @PostMapping("/convites/aceitar")
  public ResponseEntity<TokenResponse> aceitarConvite(
      @Valid @RequestBody AceitarConviteRequest request) {
    exigirCadastroComSenha();
    return ResponseEntity.ok(
        conviteService.aceitar(request.token(), request.nome(), request.senha()));
  }
}
