import { expect, test } from "@playwright/test";
import { ApiIndisponivelError, buscarNaApi, enviarParaApi, type DashboardData } from "../lib/api";
import { mensagemErroApi } from "../lib/resultado-api";
import { carregarSerieMensal, mesesAte, type MesSerie } from "../lib/serie-mensal";

/** PR I: falha da API não parece "sem dados" e a mensagem do ProblemDetail chega ao usuário. */

const fetchOriginal = globalThis.fetch;
const envOriginal = { API_URL: process.env.API_URL, VERCEL_ENV: process.env.VERCEL_ENV };
let chamadas: Array<{ url: string; init?: RequestInit }> = [];

function simularApi(responder: () => Response | Promise<Response>) {
  globalThis.fetch = (async (url: string, init?: RequestInit) => {
    chamadas.push({ url, init });
    return responder();
  }) as typeof fetch;
}

function restaurarEnv(nome: "API_URL" | "VERCEL_ENV") {
  const valor = envOriginal[nome];
  if (valor === undefined) delete process.env[nome];
  else process.env[nome] = valor;
}

test.beforeEach(() => {
  chamadas = [];
  process.env.API_URL = "http://api.teste";
  delete process.env.VERCEL_ENV;
});

test.afterEach(() => {
  globalThis.fetch = fetchOriginal;
  restaurarEnv("API_URL");
  restaurarEnv("VERCEL_ENV");
});

test("leitura: null só sem cookie ou com 401/403", async () => {
  simularApi(() => new Response(null, { status: 401 }));
  expect(await buscarNaApi("/api/categorias", undefined)).toBeNull();
  expect(chamadas).toHaveLength(0);

  expect(await buscarNaApi("/api/categorias", "t")).toBeNull();
  simularApi(() => new Response(null, { status: 403 }));
  expect(await buscarNaApi("/api/categorias", "t")).toBeNull();
});

test("leitura: lista vazia de verdade continua sendo lista vazia", async () => {
  simularApi(() => Response.json([]));

  expect(await buscarNaApi("/api/categorias", "t")).toEqual([]);
  expect(chamadas[0].url).toBe("http://api.teste/api/categorias");
  expect(chamadas[0].init?.headers).toEqual({ Authorization: "Bearer t" });
});

test("leitura: 4xx, 5xx, rede, JSON quebrado e API_URL ausente lançam ApiIndisponivelError", async () => {
  for (const status of [400, 404, 429, 500, 503]) {
    simularApi(() => new Response("<html>", { status }));
    const erro = await buscarNaApi("/api/lancamentos", "t").catch((e: unknown) => e);
    expect(erro, String(status)).toBeInstanceOf(ApiIndisponivelError);
    expect((erro as ApiIndisponivelError).status).toBe(status);
  }

  simularApi(() => Promise.reject(new TypeError("fetch failed")));
  await expect(buscarNaApi("/api/lancamentos", "t")).rejects.toBeInstanceOf(ApiIndisponivelError);

  simularApi(() => new Response("<html>", { status: 200 }));
  await expect(buscarNaApi("/api/lancamentos", "t")).rejects.toBeInstanceOf(ApiIndisponivelError);

  delete process.env.API_URL;
  await expect(buscarNaApi("/api/lancamentos", "t")).rejects.toBeInstanceOf(ApiIndisponivelError);
});

test("escrita: a mensagem do ProblemDetail chega a quem chamou", async () => {
  const detail = "Categoria do tipo ENTRADA não aceita lançamento de SAIDA";
  simularApi(() => Response.json({ detail }, { status: 400 }));

  expect(await enviarParaApi("POST", "/api/lancamentos", "t", "Genérica.", { valor: "1.00" })).toEqual({
    ok: false,
    mensagem: detail,
  });
  expect(chamadas[0].init?.method).toBe("POST");
  expect(chamadas[0].init?.body).toBe('{"valor":"1.00"}');
});

test("escrita: 5xx, rede e corpo ilegível usam o texto genérico", async () => {
  const generica = { ok: false, mensagem: "Genérica." };

  simularApi(() => Response.json({ detail: "NullPointerException" }, { status: 500 }));
  expect(await enviarParaApi("PUT", "/api/categorias/1", "t", "Genérica.", {})).toEqual(generica);

  simularApi(() => Promise.reject(new TypeError("fetch failed")));
  expect(await enviarParaApi("PUT", "/api/categorias/1", "t", "Genérica.", {})).toEqual(generica);

  simularApi(() => new Response("<html>", { status: 403 }));
  expect(await enviarParaApi("PUT", "/api/categorias/1", "t", "Genérica.", {})).toEqual(generica);
});

test("escrita: sucesso devolve o dado e 204 não tenta ler o corpo", async () => {
  simularApi(() => Response.json({ id: 7 }, { status: 201 }));
  expect(await enviarParaApi("POST", "/api/categorias", "t", "Genérica.", {})).toEqual({
    ok: true,
    dado: { id: 7 },
  });

  simularApi(() => new Response(null, { status: 204 }));
  expect(await enviarParaApi("DELETE", "/api/categorias/1", "t", "Genérica.")).toEqual({
    ok: true,
    dado: null,
  });
});

test("mensagem de erro: sessão expirada, detail vazio e corpo nulo", () => {
  expect(mensagemErroApi({ detail: "x" }, 401, "G")).toBe("Sessão expirada. Entre novamente.");
  expect(mensagemErroApi({ detail: "  " }, 400, "G")).toBe("G");
  expect(mensagemErroApi({ detail: 1 }, 400, "G")).toBe("G");
  expect(mensagemErroApi(null, 404, "G")).toBe("G");
  expect(mensagemErroApi({ erro: "do BFF" }, 409, "G")).toBe("do BFF");
});

test("meses da série atravessam a virada do ano", () => {
  expect(mesesAte(2026, 2, 4)).toEqual([
    { ano: 2025, mes: 11 },
    { ano: 2025, mes: 12 },
    { ano: 2026, mes: 1 },
    { ano: 2026, mes: 2 },
  ]);
  expect(mesesAte(2026, 12, 1)).toEqual([{ ano: 2026, mes: 12 }]);
});

const JAN: MesSerie = { ano: 2026, mes: 1, totalEntradas: "10.50", totalSaidas: "3.00" };
const FEV: MesSerie = { ano: 2026, mes: 2, totalEntradas: "7.00", totalSaidas: "1.00" };
const zerado = (ano: number, mes: number): MesSerie => ({
  ano,
  mes,
  totalEntradas: "0",
  totalSaidas: "0",
});

test("série da API é usada sem chamada por mês; mês que faltar fica zerado", async () => {
  const buscarMes = async () => {
    throw new Error("não deveria chamar");
  };

  expect(await carregarSerieMensal(2026, 2, 3, async () => [FEV, JAN], buscarMes)).toEqual([
    zerado(2025, 12),
    JAN,
    FEV,
  ]);
});

test("API sem o endpoint (404): busca só os meses anteriores, e o que falhar fica zerado", async () => {
  const pedidos: string[] = [];
  const serie = await carregarSerieMensal(
    2026,
    2,
    3,
    async () => {
      throw new ApiIndisponivelError("HTTP 404", 404);
    },
    async (ano, mes) => {
      pedidos.push(`${ano}-${mes}`);
      if (mes === 12) throw new ApiIndisponivelError("sem resposta");
      return { totalEntradas: "10.50", totalSaidas: "3.00", saldo: "7.50" } as DashboardData;
    },
  );

  expect(pedidos).toEqual(["2025-12", "2026-1"]);
  expect(serie).toEqual([zerado(2025, 12), JAN, zerado(2026, 2)]);
});

test("outra falha da série zera o gráfico sem novas chamadas", async () => {
  let porMes = 0;
  const falhas: Array<() => Promise<MesSerie[] | null>> = [
    async () => {
      throw new ApiIndisponivelError("HTTP 400", 400);
    },
    async () => {
      throw new ApiIndisponivelError("sem resposta");
    },
    async () => null,
    async () => ({}) as MesSerie[],
  ];
  for (const falha of falhas) {
    const serie = await carregarSerieMensal(2026, 2, 2, falha, async () => {
      porMes++;
      return null;
    });
    expect(serie).toEqual([zerado(2026, 1), zerado(2026, 2)]);
  }
  expect(porMes).toBe(0);
});
