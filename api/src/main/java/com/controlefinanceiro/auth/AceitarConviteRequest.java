package com.controlefinanceiro.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record AceitarConviteRequest(
    @NotBlank @Size(max = 200) String token,
    @Size(max = 120) String nome,
    @Size(min = 8, max = 72) @Pattern(regexp = "(?s).*\\S.*", message = "senha em branco")
        String senha) {}
