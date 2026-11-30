package com.controlefinanceiro.conta;

import com.controlefinanceiro.common.TenantContext;
import com.controlefinanceiro.common.UsuarioContext;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Faturas de cartão do usuário do token: listar, pagar inteira e desfazer. */
@RestController
@RequestMapping("/api/faturas-cartao")
public class FaturaCartaoController {

  private final FaturaCartaoService service;

  public FaturaCartaoController(FaturaCartaoService service) {
    this.service = service;
  }

  @GetMapping
  public ResponseEntity<List<FaturaCartaoResponse>> listar() {
    return ResponseEntity.ok(
        service.listar(TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId()));
  }

  @PostMapping("/{id}/pagar")
  public ResponseEntity<FaturaCartaoResponse> pagar(@PathVariable Long id) {
    return ResponseEntity.ok(
        service.pagar(id, TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId()));
  }

  @PostMapping("/{id}/estornar")
  public ResponseEntity<FaturaCartaoResponse> estornar(@PathVariable Long id) {
    return ResponseEntity.ok(
        service.estornar(id, TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId()));
  }
}
