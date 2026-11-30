package com.controlefinanceiro.conta;

import com.controlefinanceiro.common.TenantContext;
import com.controlefinanceiro.common.UsuarioContext;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/contas-a-pagar")
public class ContaAPagarController {

  private final ContaAPagarService service;
  private final ContaAPagarCadastroService cadastro;

  public ContaAPagarController(ContaAPagarService service, ContaAPagarCadastroService cadastro) {
    this.service = service;
    this.cadastro = cadastro;
  }

  @GetMapping
  public ResponseEntity<List<ContaAPagarResponse>> listar(
      @RequestParam(required = false) Boolean pago,
      @RequestParam(required = false) LocalDate vencimentoDe,
      @RequestParam(required = false) LocalDate vencimentoAte) {
    return ResponseEntity.ok(
        service.listar(
            TenantContext.getEmpresaId(),
            UsuarioContext.getUsuarioId(),
            pago,
            vencimentoDe,
            vencimentoAte));
  }

  /** Conta manual (origem MANUAL), pendente. */
  @PostMapping
  public ResponseEntity<ContaAPagarResponse> criar(@Valid @RequestBody ContaAPagarRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(cadastro.criar(TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId(), request));
  }

  /** Só conta pendente; paga → 409. */
  @PutMapping("/{id}")
  public ResponseEntity<ContaAPagarResponse> editar(
      @PathVariable Long id, @Valid @RequestBody ContaAPagarRequest request) {
    return ResponseEntity.ok(
        cadastro.editar(id, TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId(), request));
  }

  /** Só conta pendente; paga → 409. */
  @DeleteMapping("/{id}")
  public ResponseEntity<Void> excluir(@PathVariable Long id) {
    cadastro.excluir(id, TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId());
    return ResponseEntity.noContent().build();
  }

  /** Desfaz a baixa: exclui o lançamento do pagamento e a conta volta para pendente. */
  @PostMapping("/{id}/estornar")
  public ResponseEntity<ContaAPagarResponse> estornar(@PathVariable Long id) {
    return ResponseEntity.ok(
        service.estornar(id, TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId()));
  }

  @PatchMapping("/{id}/pagar")
  public ResponseEntity<ContaAPagarResponse> pagar(
      @PathVariable Long id, @RequestBody(required = false) ContaAPagarPagamentoRequest request) {
    LocalDate dataPagamento = request == null ? null : request.dataPagamento();
    return ResponseEntity.ok(
        service.pagar(
            id, TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId(), dataPagamento));
  }
}
