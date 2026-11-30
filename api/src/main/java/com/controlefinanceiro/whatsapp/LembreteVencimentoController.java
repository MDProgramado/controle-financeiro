package com.controlefinanceiro.whatsapp;

import com.controlefinanceiro.common.TenantContext;
import com.controlefinanceiro.common.UsuarioContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Opt-in do lembrete de vencimento pelo WhatsApp. Só o próprio usuário liga ou desliga, nos
 * telefones dele: empresa e usuário vêm do token, nunca do corpo.
 */
@RestController
@RequestMapping("/api/whatsapp/lembrete")
public class LembreteVencimentoController {

  private final UsuarioTelefoneService telefoneService;

  public LembreteVencimentoController(UsuarioTelefoneService telefoneService) {
    this.telefoneService = telefoneService;
  }

  public record LembreteRequest(@NotNull Boolean ativo) {}

  @GetMapping
  public UsuarioTelefoneService.PreferenciaLembrete obter() {
    return telefoneService.preferenciaLembrete(
        TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId());
  }

  @PutMapping
  public UsuarioTelefoneService.PreferenciaLembrete definir(
      @Valid @RequestBody LembreteRequest request) {
    return telefoneService.definirLembrete(
        TenantContext.getEmpresaId(), UsuarioContext.getUsuarioId(), request.ativo());
  }
}
