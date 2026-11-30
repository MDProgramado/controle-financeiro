"use client";

import { useEffect, useState } from "react";
import { centavosDeString, normalizarValorParaApi } from "@/lib/money";
import { formatarBRL } from "@/lib/format";

interface ContaFixa {
  id: number;
  descricao: string;
  valor: number;
  categoriaId: number;
  categoriaNome: string;
  diaVencimento: number;
  ativo: boolean;
  proximoVencimento: string;
}

type Categoria = { id: number; nome: string; tipo: string; ativo: boolean };

interface ContasFixasProps {
  /** Chamado quando uma conta fixa gera conta a pagar (criar/reativar), para recarregar a lista. */
  onAlterado: () => void;
}

function dataBr(data: string): string {
  const [ano, mes, dia] = data.slice(0, 10).split("-");
  return ano && mes && dia ? `${dia}/${mes}/${ano}` : data;
}

async function mensagemDeErro(res: Response, padrao: string): Promise<string> {
  try {
    const dados = (await res.json()) as { detail?: string; erro?: string };
    return dados.detail ?? dados.erro ?? padrao;
  } catch {
    return padrao;
  }
}

/**
 * Contas fixas: todo mês geram uma conta a pagar 10 dias antes do vencimento. Dia 31 em mês mais
 * curto vence no último dia.
 */
export function ContasFixas({ onAlterado }: ContasFixasProps) {
  const [fixas, setFixas] = useState<ContaFixa[]>([]);
  const [categorias, setCategorias] = useState<Categoria[]>([]);
  const [versao, setVersao] = useState(0);
  const [abrirForm, setAbrirForm] = useState(false);
  const [descricao, setDescricao] = useState("");
  const [valor, setValor] = useState("");
  const [dia, setDia] = useState("");
  const [categoriaId, setCategoriaId] = useState("");
  const [ocupadoId, setOcupadoId] = useState<number | "nova" | null>(null);
  const [erro, setErro] = useState<string | null>(null);

  useEffect(() => {
    let ativo = true;
    fetch("/api/contas-recorrentes")
      .then((r) => {
        if (!r.ok) throw new Error(String(r.status));
        return r.json() as Promise<ContaFixa[]>;
      })
      .then((lista) => {
        if (ativo) setFixas(lista);
      })
      .catch(() => {
        if (ativo) setErro("Não foi possível carregar as contas fixas.");
      });
    return () => {
      ativo = false;
    };
  }, [versao]);

  useEffect(() => {
    if (!abrirForm || categorias.length > 0) return;
    fetch("/api/categorias")
      .then((r) => (r.ok ? (r.json() as Promise<Categoria[]>) : []))
      .then((lista) => setCategorias(lista.filter((c) => c.tipo === "SAIDA" && c.ativo)))
      .catch(() => setErro("Não foi possível carregar as categorias."));
  }, [abrirForm, categorias.length]);

  const recarregar = () => {
    setVersao((v) => v + 1);
    onAlterado();
  };

  const criar = async (evento: React.FormEvent) => {
    evento.preventDefault();
    setErro(null);
    const valorApi = normalizarValorParaApi(valor);
    const diaNumero = Number(dia);
    if (!descricao.trim()) return setErro("Informe a descrição.");
    if (valorApi === null) return setErro("Informe um valor maior que zero, com até 2 casas.");
    if (!Number.isInteger(diaNumero) || diaNumero < 1 || diaNumero > 31) {
      return setErro("O dia do vencimento vai de 1 a 31.");
    }
    if (!categoriaId) return setErro("Escolha a categoria.");
    setOcupadoId("nova");
    try {
      const res = await fetch("/api/contas-recorrentes", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          descricao: descricao.trim(),
          valor: valorApi,
          diaVencimento: diaNumero,
          categoriaId: Number(categoriaId),
          ativo: true,
        }),
      });
      if (!res.ok) {
        setErro(await mensagemDeErro(res, "Não foi possível criar a conta fixa."));
        return;
      }
      setDescricao("");
      setValor("");
      setDia("");
      setCategoriaId("");
      setAbrirForm(false);
      recarregar();
    } finally {
      setOcupadoId(null);
    }
  };

  const alternarAtivo = async (f: ContaFixa) => {
    setErro(null);
    setOcupadoId(f.id);
    try {
      const res = await fetch(`/api/contas-recorrentes/${f.id}`, {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          descricao: f.descricao,
          valor: normalizarValorParaApi(String(f.valor)),
          diaVencimento: f.diaVencimento,
          categoriaId: f.categoriaId,
          ativo: !f.ativo,
        }),
      });
      if (!res.ok) {
        setErro(await mensagemDeErro(res, "Não foi possível alterar a conta fixa."));
        return;
      }
      recarregar();
    } finally {
      setOcupadoId(null);
    }
  };

  const excluir = async (f: ContaFixa) => {
    if (!window.confirm(`Excluir a conta fixa "${f.descricao}"? As contas já geradas continuam.`)) {
      return;
    }
    setErro(null);
    setOcupadoId(f.id);
    try {
      const res = await fetch(`/api/contas-recorrentes/${f.id}`, { method: "DELETE" });
      if (!res.ok) {
        setErro(await mensagemDeErro(res, "Não foi possível excluir a conta fixa."));
        return;
      }
      recarregar();
    } finally {
      setOcupadoId(null);
    }
  };

  const campo =
    "h-9 w-full rounded-lg border border-input bg-background px-3 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-ring";

  return (
    <section aria-labelledby="titulo-contas-fixas" className="space-y-3">
      <div className="flex items-center justify-between">
        <h2 id="titulo-contas-fixas" className="text-sm font-semibold text-foreground">
          Contas fixas
        </h2>
        <button
          type="button"
          onClick={() => setAbrirForm((v) => !v)}
          className="rounded-lg border border-border px-3 py-1.5 text-xs font-medium text-muted-foreground hover:bg-muted"
        >
          {abrirForm ? "Fechar" : "Nova conta fixa"}
        </button>
      </div>
      <p className="text-xs text-muted-foreground">
        Cada conta fixa gera a conta a pagar do mês 10 dias antes do vencimento.
      </p>
      {erro && (
        <p role="alert" className="text-sm text-destructive">
          {erro}
        </p>
      )}
      {abrirForm && (
        <form
          onSubmit={criar}
          aria-label="Nova conta fixa"
          className="grid gap-3 rounded-xl border border-border bg-card p-4 sm:grid-cols-2 lg:grid-cols-4"
        >
          <label className="flex flex-col gap-1 text-xs font-medium text-muted-foreground">
            Descrição
            <input className={campo} maxLength={200} value={descricao} onChange={(e) => setDescricao(e.target.value)} />
          </label>
          <label className="flex flex-col gap-1 text-xs font-medium text-muted-foreground">
            Valor (R$)
            <input className={campo} inputMode="decimal" placeholder="0,00" value={valor} onChange={(e) => setValor(e.target.value)} />
          </label>
          <label className="flex flex-col gap-1 text-xs font-medium text-muted-foreground">
            Dia do vencimento
            <input className={campo} inputMode="numeric" placeholder="1 a 31" value={dia} onChange={(e) => setDia(e.target.value.replace(/\D/g, ""))} />
          </label>
          <label className="flex flex-col gap-1 text-xs font-medium text-muted-foreground">
            Categoria
            <select className={campo} value={categoriaId} onChange={(e) => setCategoriaId(e.target.value)}>
              <option value="">Escolha…</option>
              {categorias.map((c) => (
                <option key={c.id} value={c.id}>
                  {c.nome}
                </option>
              ))}
            </select>
          </label>
          <div className="sm:col-span-2 lg:col-span-4">
            <button
              type="submit"
              disabled={ocupadoId === "nova"}
              className="rounded-lg bg-primary px-3 py-1.5 text-sm font-medium text-primary-foreground hover:opacity-90 disabled:opacity-50"
            >
              {ocupadoId === "nova" ? "Criando…" : "Criar conta fixa"}
            </button>
          </div>
        </form>
      )}
      {fixas.length > 0 && (
        <ul className="divide-y divide-border rounded-xl border border-border bg-card">
          {fixas.map((f) => (
            <li key={f.id} className="flex flex-wrap items-center justify-between gap-3 p-4">
              <div className="min-w-0">
                <p className={`text-sm font-medium ${f.ativo ? "text-foreground" : "text-muted-foreground line-through"}`}>
                  {f.descricao}
                </p>
                <p className="text-xs text-muted-foreground">
                  {f.categoriaNome} · todo dia {f.diaVencimento} ·{" "}
                  {f.ativo ? `próximo vencimento ${dataBr(f.proximoVencimento)}` : "pausada"}
                </p>
              </div>
              <div className="flex items-center gap-2">
                <span className="text-sm font-semibold text-foreground">
                  {formatarBRL(centavosDeString(String(f.valor)) ?? BigInt(0))}
                </span>
                <button
                  type="button"
                  disabled={ocupadoId === f.id}
                  onClick={() => alternarAtivo(f)}
                  className="rounded-lg border border-border px-3 py-1.5 text-xs font-medium text-muted-foreground hover:bg-muted disabled:opacity-50"
                >
                  {f.ativo ? "Pausar" : "Reativar"}
                </button>
                <button
                  type="button"
                  disabled={ocupadoId === f.id}
                  onClick={() => excluir(f)}
                  className="rounded-lg border border-destructive/40 px-3 py-1.5 text-xs font-medium text-destructive hover:bg-destructive/10 disabled:opacity-50"
                >
                  Excluir
                </button>
              </div>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
