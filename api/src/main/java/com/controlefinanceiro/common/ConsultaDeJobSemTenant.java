package com.controlefinanceiro.common;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Query de repositório usada SÓ por job agendado (sem token), que atravessa tenants de propósito: o
 * que ela devolve nunca vai para resposta HTTP, e cada registro gerado a partir dela carrega a
 * empresa e o usuário do próprio registro de origem. O teste de isolamento dos repositórios aceita
 * a falta de filtro por usuário apenas nos métodos com esta marca.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ConsultaDeJobSemTenant {

  /** Qual job usa e por que não há tenant. */
  String value();
}
