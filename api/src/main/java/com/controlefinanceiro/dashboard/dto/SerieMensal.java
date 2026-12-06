package com.controlefinanceiro.dashboard.dto;

import java.math.BigDecimal;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

/** Um mês da série do dashboard. Dinheiro como string, igual ao {@link DashboardResponse}. */
public record SerieMensal(
    int ano,
    int mes,
    @JsonSerialize(using = ToStringSerializer.class) BigDecimal totalEntradas,
    @JsonSerialize(using = ToStringSerializer.class) BigDecimal totalSaidas) {}
