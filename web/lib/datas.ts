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

/** "YYYY-MM-DD" que existe no calendário. Date.parse não serve: aceita 2026-02-31 (vira março). */
export function dataValida(valor: string | undefined): valor is string {
  const partes = valor && /^(\d{4})-(\d{2})-(\d{2})$/.exec(valor);
  if (!partes) return false;
  const [ano, mes, dia] = partes.slice(1).map(Number);
  const bissexto = (ano % 4 === 0 && ano % 100 !== 0) || ano % 400 === 0;
  const diasNoMes = [31, bissexto ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31][mes - 1];
  return diasNoMes !== undefined && dia >= 1 && dia <= diasNoMes;
}

/** Parâmetro ?mes da URL: "abc" ou "2026-13" cai no mês atual em vez de virar erro. */
export function mesOuAtual(
  valor: string | string[] | undefined,
  agora: Date = new Date(),
): string {
  const mes = Array.isArray(valor) ? valor[0] : valor;
  return mes && /^(19|20)\d{2}-(0[1-9]|1[0-2])$/.test(mes) ? mes : mesAtualSP(agora);
}
