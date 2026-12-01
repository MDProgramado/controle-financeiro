package com.controlefinanceiro.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegistroRequest(
    @NotBlank @Size(max = 120) String empresaNome,
    @NotBlank @Size(max = 120) String nome,
    @Email @NotBlank @Size(max = 160) String email,
    @NotBlank @Size(min = 8, max = 72) String senha) {}
