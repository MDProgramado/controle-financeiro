package com.controlefinanceiro.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.controlefinanceiro.common.LinhaInvalidaException;
import com.controlefinanceiro.common.ValidacaoException;
import com.controlefinanceiro.lancamento.LancamentoLoteRequest;
import jakarta.validation.Valid;
import java.sql.SQLException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@ExtendWith(OutputCaptureExtension.class)
class ProblemDetailExceptionHandlerTest {

  private MockMvc mvc;

  @BeforeEach
  void setup() {
    mvc =
        MockMvcBuilders.standaloneSetup(new DummyController())
            .setControllerAdvice(new ProblemDetailExceptionHandler())
            .build();
  }

  @Test
  void rotaInexistenteRetorna404ProblemDetail() throws Exception {
    mvc.perform(get("/nao-existe"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.status").value(404));
  }

  @Test
  void metodoNaoSuportadoRetorna405ProblemDetail() throws Exception {
    mvc.perform(get("/somente-post"))
        .andExpect(status().isMethodNotAllowed())
        .andExpect(jsonPath("$.status").value(405));
  }

  @Test
  void tipoInvalidoDePathVariableRetorna400ProblemDetail() throws Exception {
    mvc.perform(get("/api/lancamentos/abc"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value(400));
  }

  @Test
  void conflitoOtimistaRetorna409ProblemDetail() throws Exception {
    mvc.perform(get("/conflito"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.status").value(409))
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Atualize")));
  }

  @Test
  void validacaoDeDominioDevolveAMensagem() throws Exception {
    mvc.perform(get("/validacao"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("data é obrigatória"));
  }

  @Test
  void argumentoIlegalInternoNaoVazaMensagem() throws Exception {
    mvc.perform(get("/argumento"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("Requisição inválida"));
  }

  @Test
  void violacaoDeIntegridadeRetorna409ELogaSoOConstraint(CapturedOutput saida) throws Exception {
    mvc.perform(get("/integridade"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(contemEmail())));
    assertThat(saida.getAll()).contains("usuario_email_key").doesNotContain("joao@exemplo.com");
  }

  @Test
  void erroInternoComCausaDoBancoNaoLogaODetalhe(CapturedOutput saida) throws Exception {
    mvc.perform(get("/erro-com-causa-do-banco"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(contemEmail())));
    mvc.perform(get("/estado-com-causa-do-banco")).andExpect(status().isInternalServerError());
    mvc.perform(get("/linha-com-causa-do-banco"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.indiceLinha").value(3))
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(contemEmail())));
    assertThat(saida.getAll())
        .contains("usuario_email_key")
        .contains("DummyController") // a pilha continua no log, só sem as mensagens
        .doesNotContain("joao@exemplo.com");
  }

  @Test
  void descricaoLongaNoLoteInformaALinha() throws Exception {
    String linha =
        "{\"categoriaId\":1,\"tipo\":\"SAIDA\",\"valor\":1.00,\"data\":\"2026-12-01\",\"descricao\":\"%s\"}";
    mvc.perform(
            post("/lote")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"linhas\":[%s,%s]}"
                        .formatted(linha.formatted("ok"), linha.formatted("a".repeat(201)))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.indiceLinha").value(1))
        .andExpect(
            jsonPath("$.detail").value("linhas[1].descricao: deve ter no máximo 200 caracteres"));
  }

  private static org.hamcrest.Matcher<String> contemEmail() {
    return org.hamcrest.Matchers.containsString("joao@exemplo.com");
  }

  private static DataIntegrityViolationException violacaoDeIntegridade() {
    SQLException sql =
        new SQLException(
            "ERROR: duplicate key\n  Detail: Key (email)=(joao@exemplo.com) already exists.",
            "23505");
    return new DataIntegrityViolationException(
        sql.getMessage(),
        new org.hibernate.exception.ConstraintViolationException(
            sql.getMessage(), sql, "usuario_email_key"));
  }

  @RestController
  static class DummyController {
    @GetMapping("/validacao")
    void validacao() {
      throw new ValidacaoException("data é obrigatória");
    }

    @GetMapping("/argumento")
    void argumento() {
      throw new IllegalArgumentException("Parameter value [x] did not match expected type");
    }

    @GetMapping("/integridade")
    void integridade() {
      throw violacaoDeIntegridade();
    }

    @GetMapping("/erro-com-causa-do-banco")
    void erroComCausaDoBanco() {
      throw new RuntimeException("joao@exemplo.com", violacaoDeIntegridade());
    }

    @GetMapping("/estado-com-causa-do-banco")
    void estadoComCausaDoBanco() {
      throw new IllegalStateException(violacaoDeIntegridade());
    }

    @GetMapping("/linha-com-causa-do-banco")
    void linhaComCausaDoBanco() {
      throw LinhaInvalidaException.de(3, violacaoDeIntegridade());
    }

    @PostMapping("/lote")
    void lote(@Valid @RequestBody LancamentoLoteRequest lote) {}

    @GetMapping("/conflito")
    void conflito() {
      throw new org.springframework.orm.ObjectOptimisticLockingFailureException(Object.class, 1L);
    }

    @PostMapping("/somente-post")
    void somentePost() {}

    @GetMapping("/api/lancamentos/{id}")
    void lancamento(@org.springframework.web.bind.annotation.PathVariable Long id) {}

    @PostMapping("/eco")
    void eco(@RequestBody String body) {}
  }
}
