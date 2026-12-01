import { expect, test } from "@playwright/test";
import { NextRequest } from "next/server";
import { sessaoInvalida } from "../lib/api";
import { proxy } from "../proxy";

/**
 * PR B: o link de convite precisa funcionar para quem ainda não tem sessão, e falha da API não
 * pode virar "sessão expirada".
 */

test("convite sem sessão passa pelo proxy (não vai para /login)", () => {
  const resposta = proxy(new NextRequest("http://localhost:3000/convite/convite_valido_1234567890"));

  expect(resposta.headers.get("x-middleware-next")).toBe("1");
  expect(resposta.headers.get("location")).toBeNull();
});

test("/convite sem token continua protegido", () => {
  const resposta = proxy(new NextRequest("http://localhost:3000/convite"));

  expect(new URL(resposta.headers.get("location") ?? "").pathname).toBe("/login");
});

test("outras páginas sem sessão continuam indo para /login", () => {
  const resposta = proxy(new NextRequest("http://localhost:3000/lancamentos"));

  expect(resposta.status).toBe(307);
  expect(new URL(resposta.headers.get("location") ?? "").pathname).toBe("/login");
});

test("/convitex não é tratado como convite (prefixo exato)", () => {
  const resposta = proxy(new NextRequest("http://localhost:3000/convitex"));

  expect(new URL(resposta.headers.get("location") ?? "").pathname).toBe("/login");
});

test("só 401/403 são sessão inválida; 5xx, 429 e 400 são falha da API", () => {
  expect(sessaoInvalida(401)).toBe(true);
  expect(sessaoInvalida(403)).toBe(true);
  for (const status of [400, 404, 429, 500, 502, 503, 504]) {
    expect(sessaoInvalida(status)).toBe(false);
  }
});
