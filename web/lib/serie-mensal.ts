import { unstable_rethrow } from "next/navigation";
import { ApiIndisponivelError } from "./api-erro";
import type { ValorMonetario } from "./money";

/** Item de `GET /api/dashboard/serie?ano=&mes=&meses=` (do mês mais antigo ao mais recente). */
export type MesSerie = {
  ano: number;
  mes: number;
  totalEntradas: ValorMonetario;
  totalSaidas: ValorMonetario;
};

type Totais = Pick<MesSerie, "totalEntradas" | "totalSaidas">;

/** Os `meses` meses que terminam em ano/mes, do mais antigo ao mais recente. */
export function mesesAte(
  ano: number,
  mes: number,
  meses: number,
): Array<{ ano: number; mes: number }> {
  const fim = ano * 12 + (mes - 1);
  return Array.from({ length: meses }, (_, i) => {
    const indice = fim - (meses - 1 - i);
    return { ano: Math.floor(indice / 12), mes: (indice % 12) + 1 };
  });
}

/**
 * Série do gráfico, sempre com todos os meses. O gráfico é complemento da página, então falha da
 * API vira mês zerado e nunca erro. Web e API têm deploys separados: se a API ainda não tem o
 * endpoint (404), busca os meses anteriores um a um; o mês ano/mes a página já busca por conta
 * própria e aqui fica zerado.
 */
export async function carregarSerieMensal(
  ano: number,
  mes: number,
  meses: number,
  buscarSerie: () => Promise<MesSerie[] | null>,
  buscarMes: (ano: number, mes: number) => Promise<Totais | null>,
): Promise<MesSerie[]> {
  const referencias = mesesAte(ano, mes, meses);
  let serie: Array<MesSerie | null> = [];
  try {
    const resposta = await buscarSerie();
    if (Array.isArray(resposta)) serie = resposta;
  } catch (erro) {
    unstable_rethrow(erro);
    if (erro instanceof ApiIndisponivelError && erro.status === 404) {
      serie = await Promise.all(
        referencias.slice(0, -1).map(async (r) => {
          try {
            const totais = await buscarMes(r.ano, r.mes);
            return totais && { ...r, totalEntradas: totais.totalEntradas, totalSaidas: totais.totalSaidas };
          } catch (falha) {
            unstable_rethrow(falha);
            return null;
          }
        }),
      );
    } else {
      console.error("Série do dashboard falhou", erro instanceof Error ? erro.message : "");
    }
  }

  return referencias.map(
    (r) =>
      serie.find((item) => item?.ano === r.ano && item?.mes === r.mes) ?? {
        ...r,
        totalEntradas: "0",
        totalSaidas: "0",
      },
  );
}
