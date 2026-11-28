package com.controlefinanceiro.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Habilita os jobs {@code @Scheduled} (ex.: retenção LGPD da memória da IA). */
@Configuration
@EnableScheduling
public class AgendamentoConfig {}
