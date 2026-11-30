"use client";

import { useEffect, useState } from "react";
import { centavosDeString } from "@/lib/money";
import { formatarBRL } from "@/lib/format";

export interface FaturaCartaoItem {
  id: number;
  mesReferencia: string | null;
  dataVencimento: string;
  total: number;
  itens: number;
  pagos: number;
}

interface FaturasCartaoProps {
  /** Muda quando as contas mudam, para recarregar as faturas. */
  versao: number;
  onAlterado: () => void;
}

function mesAno(fatura: FaturaCartaoItem): string {
  const base = (fatura.mesReferencia ?? fatura.dataVencimento ?? "").slice(0, 7);
  const [ano, mes] = base.split("-");
  return ano && mes ? `${mes}/${ano}` : "—";
}

function dataBr(data: string | null): string {
  if (!data) return "—";
  const [ano, mes, dia] = data.slice(0, 10).split("-");
  return ano && mes && dia ? `${dia}/${mes}/${ano}` : data;
}

/** Faturas de cartão: pagar a fatura inteira (um lançamento por categoria) ou desfazer. */
export function FaturasCartao({ versao, onAlterado }: FaturasCartaoProps) {
  const [faturas, setFaturas] = useState<FaturaCartaoItem[]>([]);
  const [ocupadaId, setOcupadaId] = useState<number | null>(null);
  const [erro, setErro] = useState<string | null>(null);

  useEffect(() => {
    let ativo = true;
    fetch("/api/faturas-cartao")
      .then((r) => {
        if (!r.ok) throw new Error(String(r.status));
        return r.json() as Promise<FaturaCartaoItem[]>;
      })
      .then((lista) => {
        if (ativo) {
          setErro(null);
          setFaturas(lista.filter((f) => f.itens > 0));
        }
      })
      .catch(() => {
        if (ativo) setErro("Não foi possível carregar as faturas.");
      });
    return () => {
      ativo = false;
    };
  }, [versao]);

  const acao = async (id: number, operacao: "pagar" | "estornar") => {
    if (
      operacao === "estornar" &&
      !window.confirm(
        "Desfazer o pagamento da fatura? Os lançamentos da fatura serão excluídos e as contas" +
          " pagas por ela voltam a pendentes. Baixas feitas conta a conta continuam.",
      )
    ) {
      return;
    }
    setErro(null);
    setOcupadaId(id);
    try {
      const res = await fetch(`/api/faturas-cartao/${id}/${operacao}`, { method: "POST" });
      if (!res.ok) {
        let mensagem =
          operacao === "pagar" ? "Não foi possível pagar a fatura." : "Não foi possível desfazer.";
        try {
          const dados = (await res.json()) as { detail?: string; erro?: string };
          mensagem = dados.detail ?? dados.erro ?? mensagem;
        } catch {
          // mantém a mensagem padrão
        }
        setErro(mensagem);
        return;
      }
      onAlterado();
    } catch {
      setErro("Não foi possível concluir a operação na fatura.");
    } finally {
      setOcupadaId(null);
    }
  };

  if (faturas.length === 0 && !erro) {
    return null;
  }

  return (
    <section aria-labelledby="titulo-faturas" className="space-y-3">
      <h2 id="titulo-faturas" className="text-sm font-semibold text-foreground">
        Faturas de cartão
      </h2>
      {erro && (
        <p role="alert" className="text-sm text-destructive">
          {erro}
        </p>
      )}
      <ul className="grid gap-3 md:grid-cols-2">
        {faturas.map((f) => {
          const pendentes = f.itens - f.pagos;
          return (
            <li key={f.id} className="flex items-center justify-between gap-3 rounded-xl border border-border bg-card p-4">
              <div className="min-w-0">
                <p className="text-sm font-medium text-foreground">Fatura {mesAno(f)}</p>
                <p className="text-xs text-muted-foreground">
                  Vence em {dataBr(f.dataVencimento)} · {f.itens} itens · {f.pagos} pagos
                </p>
                <p className="mt-1 text-base font-semibold text-foreground">
                  {formatarBRL(centavosDeString(String(f.total)) ?? BigInt(0))}
                </p>
              </div>
              <div className="flex shrink-0 flex-col gap-2">
                {pendentes > 0 && (
                  <button
                    type="button"
                    disabled={ocupadaId === f.id}
                    onClick={() => acao(f.id, "pagar")}
                    className="rounded-lg bg-primary px-3 py-1.5 text-xs font-medium text-primary-foreground hover:opacity-90 disabled:opacity-50"
                  >
                    {ocupadaId === f.id ? "Pagando…" : "Pagar fatura inteira"}
                  </button>
                )}
                {f.pagos > 0 && (
                  <button
                    type="button"
                    disabled={ocupadaId === f.id}
                    onClick={() => acao(f.id, "estornar")}
                    className="rounded-lg border border-border px-3 py-1.5 text-xs font-medium text-muted-foreground hover:bg-muted disabled:opacity-50"
                  >
                    Desfazer
                  </button>
                )}
              </div>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
