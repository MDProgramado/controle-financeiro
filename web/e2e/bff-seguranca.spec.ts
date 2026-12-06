import { readdirSync, readFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { expect, test } from "@playwright/test";
import { NextRequest } from "next/server";
import { POST as postLogin } from "../app/api/auth/login/route";
import { POST as postLogout } from "../app/api/auth/logout/route";
import {
  desativarCategoria,
  editarCategoria,
  editarLancamento,
  excluirLancamento,
  salvarGrupo503020,
} from "../lib/api";
import { idValido } from "../lib/ids";
import { exigirMesmaOrigem } from "../lib/origem";

function status(headers: Record<string, string>): number | null {
  return exigirMesmaOrigem({ headers: new Headers(headers) })?.status ?? null;
}

test("Sec-Fetch-Site: só same-origin passa, mesmo com Origin igual ao host", () => {
  const iguais = { origin: "https://app.example", host: "app.example" };

  expect(status({ "sec-fetch-site": "same-origin" })).toBeNull();
  for (const valor of ["cross-site", "same-site", "none", "qualquer"]) {
    expect(status({ ...iguais, "sec-fetch-site": valor }), valor).toBe(403);
  }
});

test("sem Sec-Fetch-Site, Origin precisa bater com o host da requisição", () => {
  expect(status({ origin: "http://localhost:3000", host: "localhost:3000" })).toBeNull();
  expect(status({ origin: "https://mal.example", host: "app.example" })).toBe(403);
  expect(status({ origin: "https://app.example.mal.example", host: "app.example" })).toBe(403);
  expect(status({ origin: "https://app.example:8443", host: "app.example" })).toBe(403);
  expect(status({ origin: "null", host: "app.example" })).toBe(403);
  expect(status({ origin: "https://app.example" })).toBe(403);
});

test("atrás do proxy da Vercel valem x-forwarded-host e x-forwarded-proto", () => {
  const preview = {
    host: "interno.local",
    "x-forwarded-host": "web-git-fase-h.vercel.app",
    "x-forwarded-proto": "https",
  };

  expect(status({ ...preview, origin: "https://web-git-fase-h.vercel.app" })).toBeNull();
  expect(status({ ...preview, origin: "https://WEB-git-fase-h.vercel.app:443" })).toBeNull();
  expect(status({ ...preview, origin: "http://web-git-fase-h.vercel.app" })).toBe(403);
  expect(status({ ...preview, origin: "https://interno.local" })).toBe(403);
  expect(status({ ...preview, origin: "https://outra.vercel.app" })).toBe(403);
});

test("sem Sec-Fetch-Site nem Origin recusa no formato de erro do BFF", async () => {
  const resposta = exigirMesmaOrigem({ headers: new Headers({ host: "app.example" }) });

  expect(resposta?.status).toBe(403);
  expect(resposta?.headers.get("cache-control")).toBe("no-store");
  expect(await resposta?.json()).toEqual({ erro: "Origem não permitida" });
});

test("login e logout recusam requisição de outro site antes de qualquer efeito", async () => {
  const deOutroSite = (rota: string) =>
    new NextRequest(`http://localhost:3000${rota}`, {
      method: "POST",
      headers: { "sec-fetch-site": "cross-site" },
    });

  expect((await postLogin(deOutroSite("/api/auth/login"))).status).toBe(403);
  expect((await postLogout(deOutroSite("/api/auth/logout"))).status).toBe(403);
});

const EXPORT_DE_ESCRITA =
  /^export\s+(?:(?:async\s+)?function|const|let|var)\s+(?:POST|PUT|PATCH|DELETE)\b|^export\s*(?:const\s*)?\{[^}]*\b(?:POST|PUT|PATCH|DELETE)\b/;

function rotas(pasta: string): string[] {
  return readdirSync(pasta, { recursive: true, encoding: "utf8" })
    .filter((arquivo) => /(^|[\\/])route\.tsx?$/.test(arquivo))
    .map((arquivo) => join(pasta, arquivo));
}

/**
 * Handlers de escrita sem a checagem. Protegido é o que chama `exigirMesmaOrigem(` ou o que só fala
 * com a API por `encaminharParaApi(` (que checa por dentro). Chamar `fetch` ou mexer em cookie por
 * conta própria exige a checagem explícita.
 */
function handlersDesprotegidos(codigo: string): string[] {
  return codigo
    .split(/^(?=export\b)/m)
    .filter((bloco) => EXPORT_DE_ESCRITA.test(bloco))
    .filter((bloco) => {
      if (bloco.includes("exigirMesmaOrigem(")) return false;
      const soEncaminha =
        bloco.includes("encaminharParaApi(") &&
        !/\bfetch\(|\bcookies\(|setSessionCookie\(/.test(bloco);
      return !soEncaminha;
    })
    .map((bloco) => bloco.split("\n")[0]);
}

test("toda rota do BFF que altera dados confere a origem", () => {
  const arquivos = rotas(resolve(process.cwd(), "app"));
  const deEscrita = arquivos.filter((arquivo) =>
    /^export .*\b(POST|PUT|PATCH|DELETE)\b/m.test(readFileSync(arquivo, "utf8")),
  );
  expect(deEscrita.length).toBeGreaterThan(15);

  const desprotegidos = arquivos.flatMap((arquivo) =>
    handlersDesprotegidos(readFileSync(arquivo, "utf8")).map((linha) => `${arquivo}: ${linha}`),
  );
  expect(desprotegidos).toEqual([]);

  const bff = readFileSync(resolve(process.cwd(), "lib/bff.ts"), "utf8");
  const checagem = bff.indexOf("exigirMesmaOrigem(");
  expect(checagem).toBeGreaterThan(-1);
  expect(checagem).toBeLessThan(bff.indexOf("await fetch("));
});

test("a varredura acusa handler de escrita sem a checagem", () => {
  const leitura = "export async function GET() {\n  return fetch(url);\n}\n";

  expect(handlersDesprotegidos(leitura)).toEqual([]);
  for (const ruim of [
    "export async function POST() {\n  return fetch(url);\n}\n",
    "export const DELETE = async () => fetch(url);\n",
    "export { handler as PUT };\n",
    `${leitura}export async function PATCH(request: Request) {\n  (await cookies()).delete("x");\n}\n`,
  ]) {
    expect(handlersDesprotegidos(ruim), ruim).toHaveLength(1);
  }
});

test("idValido aceita só inteiro seguro positivo", () => {
  expect(idValido(1)).toBe(true);
  expect(idValido(Number.MAX_SAFE_INTEGER)).toBe(true);
  for (const id of [0, -1, 1.5, NaN, Infinity, Number.MAX_SAFE_INTEGER + 1, "1", "1/../2", null, undefined]) {
    expect(idValido(id), String(id)).toBe(false);
  }
});

test("helpers da API recusam id inválido sem chamar a API", async () => {
  // Server action recebe o que o navegador mandar: o tipo number não vale em runtime.
  const id = "1/../../usuarios/2" as unknown as number;
  const lancamento = { categoriaId: 1, tipo: "SAIDA", valor: "1.00", data: "2026-01-01" };

  // Com id válido, cookies() lançaria fora de uma requisição: o retorno prova que parou antes.
  expect(await editarLancamento(id, lancamento)).toBeNull();
  expect(await excluirLancamento(id)).toBe(false);
  expect(await editarCategoria(id, { nome: "x", tipo: "SAIDA", pessoal: false })).toBeNull();
  expect(await desativarCategoria(id)).toBe(false);
  expect(await salvarGrupo503020(id, "NECESSIDADES" as never)).toBeNull();
});
