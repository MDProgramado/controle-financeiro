package com.controlefinanceiro.whatsapp;

import java.util.ArrayList;
import java.util.List;

/**
 * Divide uma resposta longa em mensagens do WhatsApp: a Cloud API aceita até 4096 caracteres no
 * corpo de texto. Corta em fim de parágrafo, senão em fim de linha, senão em fim de frase, senão em
 * espaço; só corta no meio da palavra quando não há outro jeito. No máximo 3 partes: o que passar
 * disso é cortado e a última parte termina com "…".
 */
public final class DivisorMensagem {

  static final int MAXIMO_CARACTERES = 4000;
  static final int MAXIMO_PARTES = 3;
  private static final String RETICENCIAS = "…";

  private DivisorMensagem() {}

  public static List<String> dividir(String texto) {
    return dividir(texto, MAXIMO_CARACTERES, MAXIMO_PARTES);
  }

  static List<String> dividir(String texto, int maximo, int maximoPartes) {
    if (maximo < 3 || maximoPartes < 1) {
      throw new IllegalArgumentException("maximo >= 3 e maximoPartes >= 1");
    }
    String restante = texto == null ? "" : texto.strip();
    if (restante.length() <= maximo) {
      return List.of(restante);
    }
    List<String> partes = new ArrayList<>();
    while (!restante.isEmpty()) {
      if (restante.length() <= maximo) {
        partes.add(restante);
        break;
      }
      if (partes.size() == maximoPartes - 1) {
        int corte = pontoDeCorte(restante, maximo - RETICENCIAS.length());
        partes.add(restante.substring(0, corte).strip() + RETICENCIAS);
        break;
      }
      int corte = pontoDeCorte(restante, maximo);
      partes.add(restante.substring(0, corte).strip());
      restante = restante.substring(corte).strip();
    }
    return List.copyOf(partes);
  }

  /** Posição (exclusiva) até onde vai a parte: o melhor ponto natural dentro do limite. */
  private static int pontoDeCorte(String texto, int limite) {
    String janela = texto.substring(0, Math.min(limite, texto.length()));
    int minimo = limite / 3; // não corta cedo demais só para achar um parágrafo
    int paragrafo = janela.lastIndexOf("\n\n");
    if (paragrafo >= minimo) {
      return paragrafo;
    }
    int linha = janela.lastIndexOf('\n');
    if (linha >= minimo) {
      return linha;
    }
    int frase = ultimoFimDeFrase(janela);
    if (frase >= minimo) {
      return frase;
    }
    int espaco = janela.lastIndexOf(' ');
    if (espaco >= minimo) {
      return espaco;
    }
    // Corte seco: recua 1 se cairia no meio de um par surrogate (emoji), que viraria JSON inválido.
    int corte = janela.length();
    if (corte > 1 && corte < texto.length() && Character.isHighSurrogate(texto.charAt(corte - 1))) {
      corte--;
    }
    return corte;
  }

  /** Posição logo depois do último ". ", "! " ou "? " da janela (o ponto fica na parte). */
  private static int ultimoFimDeFrase(String janela) {
    int melhor = -1;
    for (String fim : new String[] {". ", "! ", "? "}) {
      int i = janela.lastIndexOf(fim);
      if (i >= 0) {
        melhor = Math.max(melhor, i + 1);
      }
    }
    return melhor;
  }
}
