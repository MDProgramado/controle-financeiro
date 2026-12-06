package com.controlefinanceiro.dashboard.dto;

import java.math.BigDecimal;

/** Linha da agregação por mês e tipo (ENTRADA | SAIDA); mês sem lançamento não gera linha. */
public record TotalMensal(Integer ano, Integer mes, String tipo, BigDecimal total) {}
