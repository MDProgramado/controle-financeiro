package com.controlefinanceiro.usuario;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ConviteRequest(
    @Email @NotBlank @Size(max = 160) String email, @NotBlank String role) {}
