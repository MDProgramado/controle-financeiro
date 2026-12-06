package com.controlefinanceiro.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.controlefinanceiro.empresa.Empresa;
import com.controlefinanceiro.usuario.Usuario;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

class JwtServiceTest {

  private static final String SEGREDO = "fixture-jwt-somente-testes-it-0123456789abcdef";

  private final JwtService service = new JwtService(SEGREDO);

  @Test
  void tokenContemUsuarioIdETokenVersion() {
    Empresa empresa = new Empresa();
    empresa.setId(42L);
    Usuario usuario = new Usuario();
    usuario.setId(7L);
    usuario.setEmail("user@teste.com");
    usuario.setEmpresa(empresa);
    usuario.setRole("USER");
    usuario.setTokenVersion(3);

    Jwt jwt = service.jwtDecoder().decode(service.gerarToken(usuario));

    assertThat(jwt.getSubject()).isEqualTo("user@teste.com");
    assertThat((Object) jwt.getClaim("empresa_id")).isEqualTo(42L);
    assertThat((Object) jwt.getClaim("usuario_id")).isEqualTo(7L);
    assertThat((Object) jwt.getClaim("role")).isEqualTo("USER");
    assertThat((Object) jwt.getClaim("token_version")).isEqualTo(3L);
    assertThat(jwt.getClaimAsString("iss")).isEqualTo("controle-financeiro");
    assertThat(jwt.getAudience()).containsExactly("controle-financeiro-api");
  }

  @Test
  void tokenAntigoSemIssEAudContinuaValido() {
    var chave =
        new javax.crypto.spec.SecretKeySpec(
            SEGREDO.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256");
    java.time.Instant agora = java.time.Instant.now();
    String antigo =
        new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(chave))
            .encode(
                JwtEncoderParameters.from(
                    JwsHeader.with(MacAlgorithm.HS256).build(),
                    JwtClaimsSet.builder()
                        .subject("user@teste.com")
                        .issuedAt(agora)
                        .expiresAt(agora.plusSeconds(60))
                        .build()))
            .getTokenValue();

    assertThat(service.jwtDecoder().decode(antigo).getSubject()).isEqualTo("user@teste.com");
  }
}
