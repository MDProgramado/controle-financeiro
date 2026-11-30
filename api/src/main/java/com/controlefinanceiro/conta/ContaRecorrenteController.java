package com.controlefinanceiro.conta;

import com.controlefinanceiro.common.TenantContext;
import com.controlefinanceiro.common.UsuarioContext;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Contas fixas (recorrentes) do usuário do token. */
@RestController
@RequestMapping("/api/contas-recorrentes")
public class ContaRecorrenteController {

  private final ContaRecorrenteService service;

  public ContaRecorrenteController(ContaRecorrenteService service) {
    this.service = service;
  }

  @GetMapping
  public ResponseEntity<List<ContaRecorrenteResponse>> listar() {
    return ResponseEntity.ok(
        service.listar(TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId()));
  }

  @PostMapping
  public ResponseEntity<ContaRecorrenteResponse> criar(
      @Valid @RequestBody ContaRecorrenteRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(service.criar(TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId(), request));
  }

  @PutMapping("/{id}")
  public ResponseEntity<ContaRecorrenteResponse> editar(
      @PathVariable Long id, @Valid @RequestBody ContaRecorrenteRequest request) {
    return ResponseEntity.ok(
        service.editar(id, TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId(), request));
  }

  @DeleteMapping("/{id}")
  public ResponseEntity<Void> excluir(@PathVariable Long id) {
    service.excluir(id, TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId());
    return ResponseEntity.noContent().build();
  }
}
