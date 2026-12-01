package com.controlefinanceiro.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.controlefinanceiro.usuario.TenantOnboardingService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

/** PR A: cadastro com senha desligado, e-mail sem caixa, freio de força bruta e logout real. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class AuthSegurancaIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("pgvector/pgvector:pg16");

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper mapper;
  @Autowired private TenantOnboardingService onboarding;

  private MvcResult login(String email, String senha, String origem) throws Exception {
    return mvc.perform(
            post("/api/auth/login")
                .with(
                    r -> {
                      r.setRemoteAddr(origem);
                      return r;
                    })
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"senha\":\"" + senha + "\"}"))
        .andReturn();
  }

  @Test
  @DisplayName("cadastro com senha fica desligado por padrão (404): não dá para criar conta alheia")
  void registroDesligado() throws Exception {
    mvc.perform(
            post("/api/auth/registro")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"empresaNome\":\"X\",\"nome\":\"X\",\"email\":\"vitima@gmail.com\","
                        + "\"senha\":\"senha-do-atacante\"}"))
        .andExpect(status().isNotFound());
  }

  @Test
  @DisplayName("login aceita o e-mail com maiúsculas e espaços (teclado do celular)")
  void emailSemCaixa() throws Exception {
    onboarding.onboarding("Caixa", "Maria", "maria.caixa@teste.com", "senha-forte-1");

    assertThat(login("  Maria.Caixa@Teste.com ", "senha-forte-1", "10.0.0.1").getResponse())
        .extracting(r -> r.getStatus())
        .isEqualTo(200);
  }

  @Test
  @DisplayName(
      "5 senhas erradas bloqueiam o e-mail (429), até com a senha certa; outro e-mail segue")
  void forcaBrutaPorEmail() throws Exception {
    onboarding.onboarding("Bruta", "Ana", "ana.bruta@teste.com", "senha-forte-1");
    onboarding.onboarding("Bruta2", "Bia", "bia.bruta@teste.com", "senha-forte-1");

    for (int i = 0; i < LimiteLoginService.FALHAS_POR_EMAIL; i++) {
      assertThat(login("ana.bruta@teste.com", "errada-" + i, "10.0.0.2").getResponse().getStatus())
          .isEqualTo(401);
    }
    MvcResult bloqueado = login("ana.bruta@teste.com", "senha-forte-1", "10.0.0.2");
    assertThat(bloqueado.getResponse().getStatus()).isEqualTo(429);
    // Mensagem genérica: não revela se a senha estava certa nem se o e-mail existe.
    assertThat(bloqueado.getResponse().getContentAsString()).contains("Muitas tentativas");

    assertThat(login("bia.bruta@teste.com", "senha-forte-1", "10.0.0.2").getResponse().getStatus())
        .isEqualTo(200);
  }

  @Test
  @DisplayName("aceitar convite com senha fica desligado (404), como o cadastro com senha")
  void conviteComSenhaDesligado() throws Exception {
    mvc.perform(
            post("/api/auth/convites/aceitar")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"qualquer\",\"nome\":\"X\",\"senha\":\"senha-forte-1\"}"))
        .andExpect(status().isNotFound());
  }

  @Test
  @DisplayName("e-mail inexistente também é bloqueado após 5 tentativas (sem revelar quem existe)")
  void bloqueioSemEnumeracao() throws Exception {
    for (int i = 0; i < LimiteLoginService.FALHAS_POR_EMAIL; i++) {
      assertThat(login("ninguem@teste.com", "x" + i, "10.0.0.4").getResponse().getStatus())
          .isEqualTo(401);
    }
    assertThat(login("ninguem@teste.com", "x", "10.0.0.4").getResponse().getStatus())
        .isEqualTo(429);
  }

  @Test
  @DisplayName("logout revoga o token: o mesmo JWT deixa de funcionar")
  void logoutRevogaToken() throws Exception {
    onboarding.onboarding("Sair", "Caio", "caio.sair@teste.com", "senha-forte-1");
    String token =
        mapper
            .readTree(
                login("caio.sair@teste.com", "senha-forte-1", "10.0.0.3")
                    .getResponse()
                    .getContentAsString())
            .get("token")
            .asString();

    mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk());
    mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + token))
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
        .andExpect(status().isUnauthorized());
    // Sem token, logout é 401 (não revoga nada de ninguém).
    mvc.perform(post("/api/auth/logout")).andExpect(status().isUnauthorized());
  }
}
