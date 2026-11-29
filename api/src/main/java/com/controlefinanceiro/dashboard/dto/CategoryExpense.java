package com.controlefinanceiro.dashboard.dto;

import java.math.BigDecimal;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

/**
 * Item do breakdown por categoria de SAÍDA. R3 gate: SEM campo empresa_id — o tenant vem
 * exclusivamente do token JWT.
 */
public record CategoryExpense(
    Long id, String nome, @JsonSerialize(using = ToStringSerializer.class) BigDecimal total) {}
