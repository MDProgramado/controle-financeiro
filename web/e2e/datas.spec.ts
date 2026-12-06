import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { expect, test } from "@playwright/test";
import { dataValida, hojeSP,mesAtualSP, mesOuAtual } from "../lib/datas";

// 23:30 de 15/07/2026 em São Paulo; em UTC já é dia 16.
const NOITE = new Date("2026-07-15T23:30:00-03:00");
// 23:30 do último dia do mês; em UTC já é o mês seguinte.
const FIM_DO_MES = new Date("2026-02-28T23:30:00-03:00");
// 23:30 de 31/12; em UTC já é o ano seguinte.
const FIM_DO_ANO = new Date("2026-12-31T23:30:00-03:00");

test("às 23:30 em São Paulo hoje ainda não virou amanhã", () => {
  expect(NOITE.toISOString().slice(0, 10)).toBe("2026-07-16");
  expect(hojeSP(NOITE)).toBe("2026-07-15");
});

test("o dia vira à meia-noite de São Paulo", () => {
  expect(hojeSP(new Date("2026-07-16T02:59:59.999Z"))).toBe("2026-07-15");
  expect(hojeSP(new Date("2026-07-16T03:00:00Z"))).toBe("2026-07-16");
});

test("no último dia do mês o mês atual não adianta", () => {
  expect(hojeSP(FIM_DO_MES)).toBe("2026-02-28");
  expect(mesAtualSP(FIM_DO_MES)).toBe("2026-02");
});

test("no último dia do ano o ano não adianta", () => {
  expect(hojeSP(FIM_DO_ANO)).toBe("2026-12-31");
  expect(mesAtualSP(FIM_DO_ANO)).toBe("2026-12");
  expect(mesAtualSP(new Date("2027-01-01T00:00:00-03:00"))).toBe("2027-01");
});

test("mês válido da URL é mantido", () => {
  expect(mesOuAtual("2025-01", FIM_DO_ANO)).toBe("2025-01");
  expect(mesOuAtual("1999-12", FIM_DO_ANO)).toBe("1999-12");
  expect(mesOuAtual(["2025-03", "2025-04"], FIM_DO_ANO)).toBe("2025-03");
});

test("mês ausente ou inválido cai no mês atual de São Paulo", () => {
  const invalidos = [
    undefined,
    "",
    "abc",
    "2026-13",
    "2026-00",
    "2026-1",
    "2026-01-01",
    "0026-01",
    "2026-01\n",
  ];
  for (const invalido of invalidos) {
    expect(mesOuAtual(invalido, FIM_DO_ANO)).toBe("2026-12");
  }
  expect(mesOuAtual([], FIM_DO_ANO)).toBe("2026-12");
});

test("data de filtro precisa existir no calendário", () => {
  for (const data of ["2026-02-28", "2028-02-29", "2000-02-29", "2026-04-30", "2026-12-31"]) {
    expect(dataValida(data), data).toBe(true);
  }
  for (const data of [
    undefined,
    "",
    "abc",
    "2026-02-29",
    "2026-02-31",
    "1900-02-29",
    "2026-04-31",
    "2026-00-10",
    "2026-13-01",
    "2026-01-00",
    "2026-1-1",
    "2026-01-01\n",
    "2026-01-01T00:00",
  ]) {
    expect(dataValida(data), data).toBe(false);
  }
});

test("telas não calculam data de negócio em UTC", () => {
  const telas = [
    "app/page.tsx",
    "app/lancamentos/page.tsx",
    "components/LancamentoFormDialog.tsx",
    "components/LoteSheet.tsx",
    "components/MonthSelector.tsx",
  ];
  for (const tela of telas) {
    const codigo = readFileSync(resolve(process.cwd(), tela), "utf8");
    expect(codigo, tela).not.toMatch(/toISOString|new Date\(\)/);
  }
});
