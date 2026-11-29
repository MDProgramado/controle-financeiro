package com.controlefinanceiro.ai.springai;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Preço por modelo em USD por milhão de tokens ({@code ai.precos.<modelo>.entrada/saida}), usado
 * para o custo quando a resposta não traz o {@code usage.cost} da OpenRouter. Sem preço
 * configurado, o custo fica zero (os tokens continuam registrados).
 */
@Component
public class PrecosIa {

  private static final BigDecimal MILHAO = new BigDecimal("1000000");

  private final Environment env;

  public PrecosIa(Environment env) {
    this.env = env;
  }

  /** Custo em USD; zero sem preço configurado para o modelo. */
  public BigDecimal custo(String modelo, long tokensEntrada, long tokensSaida) {
    BigDecimal entrada = preco(modelo, "entrada");
    BigDecimal saida = preco(modelo, "saida");
    if (entrada == null && saida == null) {
      return BigDecimal.ZERO;
    }
    BigDecimal total =
        (entrada == null ? BigDecimal.ZERO : entrada.multiply(BigDecimal.valueOf(tokensEntrada)))
            .add(saida == null ? BigDecimal.ZERO : saida.multiply(BigDecimal.valueOf(tokensSaida)));
    return total.divide(MILHAO, 8, RoundingMode.HALF_EVEN);
  }

  public boolean temPreco(String modelo) {
    return preco(modelo, "entrada") != null || preco(modelo, "saida") != null;
  }

  private BigDecimal preco(String modelo, String tipo) {
    if (modelo == null) {
      return null;
    }
    // Nome de modelo tem "/" e "-": aceita a chave crua e a forma com colchetes do YAML.
    for (String chave :
        new String[] {"ai.precos." + modelo + "." + tipo, "ai.precos[" + modelo + "]." + tipo}) {
      String valor = env.getProperty(chave);
      if (valor != null && !valor.isBlank()) {
        try {
          return new BigDecimal(valor.trim());
        } catch (NumberFormatException e) {
          return null;
        }
      }
    }
    return null;
  }
}
