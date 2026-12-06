/**
 * Datas de negócio são sempre de America/Sao_Paulo. toISOString() é UTC (depois das 21h já é
 * amanhã) e o fuso local do servidor na Vercel também é UTC.
 */
const FORMATO_SP = new Intl.DateTimeFormat("en-CA", {
  timeZone: "America/Sao_Paulo",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
});

/** Dia em São Paulo no formato "YYYY-MM-DD". */
export function hojeSP(agora: Date = new Date()): string {
  const partes = FORMATO_SP.formatToParts(agora);
  const parte = (tipo: Intl.DateTimeFormatPartTypes) =>
    partes.find((p) => p.type === tipo)?.value ?? "";
  return `${parte("year")}-${parte("month")}-${parte("day")}`;
}

/** Mês em São Paulo no formato "YYYY-MM". */
export function mesAtualSP(agora: Date = new Date()): string {
  return hojeSP(agora).slice(0, 7);
}

/** Parâmetro ?mes da URL: "abc" ou "2026-13" cai no mês atual em vez de virar erro. */
export function mesOuAtual(
  valor: string | string[] | undefined,
  agora: Date = new Date(),
): string {
  const mes = Array.isArray(valor) ? valor[0] : valor;
  return mes && /^(19|20)\d{2}-(0[1-9]|1[0-2])$/.test(mes) ? mes : mesAtualSP(agora);
}
