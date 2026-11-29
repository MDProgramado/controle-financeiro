package com.controlefinanceiro.ai.springai;

import java.lang.reflect.Type;
import org.springframework.ai.tool.execution.ToolCallResultConverter;

/**
 * Devolve o texto da ferramenta ao modelo como está. O conversor padrão do Spring AI serializa o
 * {@code String} como JSON (aspas e {@code \n} escapados), e o modelo deixaria de ver o bloco
 * {@code <resultado_ferramenta>} no mesmo formato do motor legado.
 */
public class ResultadoTextoConverter implements ToolCallResultConverter {

  @Override
  public String convert(Object resultado, Type tipo) {
    return resultado == null ? "" : resultado.toString();
  }
}
