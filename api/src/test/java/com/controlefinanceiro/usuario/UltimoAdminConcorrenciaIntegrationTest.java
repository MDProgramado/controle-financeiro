package com.controlefinanceiro.usuario;

import static org.assertj.core.api.Assertions.assertThat;

import com.controlefinanceiro.common.UltimoAdminAtivoException;
import com.controlefinanceiro.common.UsuarioAuth;
import com.controlefinanceiro.common.UsuarioAuthAuthenticationToken;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Dois ADMIN rebaixando um ao outro ao mesmo tempo: a empresa nunca fica sem ADMIN. */
@Testcontainers
@SpringBootTest
@ActiveProfiles("it")
class UltimoAdminConcorrenciaIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  @Autowired private UsuarioService service;
  @Autowired private JdbcTemplate jdbc;

  @RepeatedTest(5)
  @DisplayName("um rebaixamento passa, o outro é recusado")
  void rebaixamentoCruzado() throws Exception {
    Long empresa =
        jdbc.queryForObject(
            "INSERT INTO empresa(nome) VALUES (?) RETURNING id",
            Long.class,
            "Admins " + UUID.randomUUID());
    Long a = criarAdmin(empresa);
    Long b = criarAdmin(empresa);
    CyclicBarrier largada = new CyclicBarrier(2);

    try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
      Future<Boolean> aRebaixaB = executor.submit(rebaixar(empresa, a, b, largada));
      Future<Boolean> bRebaixaA = executor.submit(rebaixar(empresa, b, a, largada));

      assertThat(List.of(aRebaixaB.get(30, TimeUnit.SECONDS), bRebaixaA.get(30, TimeUnit.SECONDS)))
          .containsExactlyInAnyOrder(true, false);
    }
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM usuario WHERE empresa_id = ? AND role = 'ADMIN' AND ativo",
                Long.class,
                empresa))
        .isEqualTo(1);
  }

  /** {@code true} se rebaixou; {@code false} se foi recusado por ser o último ADMIN. */
  private Callable<Boolean> rebaixar(Long empresa, Long autor, Long alvo, CyclicBarrier largada) {
    return () -> {
      SecurityContextHolder.getContext()
          .setAuthentication(
              new UsuarioAuthAuthenticationToken(
                  new UsuarioAuth("autor@teste.com", empresa, autor, 0, "ADMIN"), List.of()));
      try {
        largada.await(10, TimeUnit.SECONDS);
        service.atualizar(alvo, new AtualizarUsuarioRequest("Alvo", "USER"));
        return true;
      } catch (UltimoAdminAtivoException e) {
        return false;
      } finally {
        SecurityContextHolder.clearContext();
      }
    };
  }

  private Long criarAdmin(Long empresa) {
    return jdbc.queryForObject(
        "INSERT INTO usuario(empresa_id, email, senha_hash, nome, role, ativo, email_verificado,"
            + " token_version) VALUES (?, ?, 'x', 'Admin', 'ADMIN', true, true, 0) RETURNING id",
        Long.class,
        empresa,
        UUID.randomUUID() + "@teste.com");
  }
}
