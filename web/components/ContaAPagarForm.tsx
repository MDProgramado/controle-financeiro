"use client";

import { useEffect, useState } from "react";
import { normalizarValorParaApi } from "@/lib/money";

type Categoria = { id: number; nome: string; tipo: string; ativo: boolean };

export interface ContaEmEdicao {
  id: string;
  descricao: string;
  valor: number;
  dataVencimento: string | null;
  categoriaId?: number | null;
  parcelaAtual?: number | null;
  parcelaTotal?: number | null;
}

interface ContaAPagarFormProps {
  /** Conta a editar; sem ela, cria uma nova. */
  conta?: ContaEmEdicao | null;
  onSalvo: () => void;
  onCancelar: () => void;
}

/** Valor da API (número) para o campo em pt-BR: 1500.5 -> "1500,50". */
function valorParaCampo(valor: number): string {
  return valor.toFixed(2).replace(".", ",");
}

/**
 * Formulário de conta a pagar manual. A data de vencimento vai como "YYYY-MM-DD" do próprio input
 * (sem Date/UTC) e o valor normalizado para a API ("1500.00"); a validação final é da API.
 */
export function ContaAPagarForm({ conta, onSalvo, onCancelar }: ContaAPagarFormProps) {
  const editando = Boolean(conta);
  const [categorias, setCategorias] = useState<Categoria[]>([]);
  const [descricao, setDescricao] = useState(conta?.descricao ?? "");
  const [valor, setValor] = useState(conta ? valorParaCampo(conta.valor) : "");
  const [vencimento, setVencimento] = useState(conta?.dataVencimento?.slice(0, 10) ?? "");
  const [categoriaId, setCategoriaId] = useState(conta?.categoriaId ? String(conta.categoriaId) : "");
  const [parcelaAtual, setParcelaAtual] = useState(conta?.parcelaAtual ? String(conta.parcelaAtual) : "");
  const [parcelaTotal, setParcelaTotal] = useState(conta?.parcelaTotal ? String(conta.parcelaTotal) : "");
  const [erro, setErro] = useState<string | null>(null);
  const [salvando, setSalvando] = useState(false);

  useEffect(() => {
    let ativo = true;
    fetch("/api/categorias")
      .then((r) => (r.ok ? (r.json() as Promise<Categoria[]>) : []))
      .then((lista) => {
        // Inativa só aparece se for a categoria atual da conta (edição).
        if (ativo) {
          setCategorias(
            lista.filter(
              (c) => c.tipo === "SAIDA" && (c.ativo || c.id === conta?.categoriaId),
            ),
          );
        }
      })
      .catch(() => {
        if (ativo) setErro("Não foi possível carregar as categorias.");
      });
    return () => {
      ativo = false;
    };
  }, [conta?.categoriaId]);

  const salvar = async (evento: React.FormEvent) => {
    evento.preventDefault();
    setErro(null);
    const valorApi = normalizarValorParaApi(valor);
    if (!descricao.trim()) return setErro("Informe a descrição.");
    if (valorApi === null) return setErro("Informe um valor maior que zero, com até 2 casas.");
    if (!/^\d{4}-\d{2}-\d{2}$/.test(vencimento)) return setErro("Informe o vencimento.");
    if (!categoriaId) return setErro("Escolha a categoria.");

    setSalvando(true);
    try {
      const res = await fetch(editando ? `/api/contas-a-pagar/${conta!.id}` : "/api/contas-a-pagar", {
        method: editando ? "PUT" : "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          descricao: descricao.trim(),
          valor: valorApi,
          vencimento,
          categoriaId: Number(categoriaId),
          parcelaAtual: parcelaAtual ? Number(parcelaAtual) : null,
          parcelaTotal: parcelaTotal ? Number(parcelaTotal) : null,
        }),
      });
      if (!res.ok) {
        let mensagem = "Não foi possível salvar a conta.";
        try {
          const dados = (await res.json()) as { detail?: string; erro?: string };
          mensagem = dados.detail ?? dados.erro ?? mensagem;
        } catch {
          // mantém a mensagem padrão
        }
        setErro(mensagem);
        return;
      }
      onSalvo();
    } catch {
      setErro("Não foi possível salvar a conta.");
    } finally {
      setSalvando(false);
    }
  };

  const campo =
    "h-9 w-full rounded-lg border border-input bg-background px-3 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-ring";

  return (
    <form
      onSubmit={salvar}
      aria-label={editando ? "Editar conta a pagar" : "Nova conta a pagar"}
      className="grid gap-3 rounded-xl border border-border bg-card p-4 sm:grid-cols-2 lg:grid-cols-3"
    >
      <label className="flex flex-col gap-1 text-xs font-medium text-muted-foreground sm:col-span-2 lg:col-span-1">
        Descrição
        <input className={campo} value={descricao} maxLength={200} onChange={(e) => setDescricao(e.target.value)} />
      </label>
      <label className="flex flex-col gap-1 text-xs font-medium text-muted-foreground">
        Valor (R$)
        <input className={campo} inputMode="decimal" placeholder="0,00" value={valor} onChange={(e) => setValor(e.target.value)} />
      </label>
      <label className="flex flex-col gap-1 text-xs font-medium text-muted-foreground">
        Vencimento
        <input className={campo} type="date" value={vencimento} onChange={(e) => setVencimento(e.target.value)} />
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
        <div className="grid grid-cols-2 gap-3">
          <label className="flex flex-col gap-1 text-xs font-medium text-muted-foreground">
            Parcela
            <input className={campo} inputMode="numeric" value={parcelaAtual} onChange={(e) => setParcelaAtual(e.target.value.replace(/\D/g, ""))} />
          </label>
          <label className="flex flex-col gap-1 text-xs font-medium text-muted-foreground">
            de
            <input className={campo} inputMode="numeric" value={parcelaTotal} onChange={(e) => setParcelaTotal(e.target.value.replace(/\D/g, ""))} />
          </label>
        </div>
      {erro && (
        <p role="alert" className="text-sm text-destructive sm:col-span-2 lg:col-span-3">
          {erro}
        </p>
      )}
      <div className="flex gap-2 sm:col-span-2 lg:col-span-3">
        <button
          type="submit"
          disabled={salvando}
          className="rounded-lg bg-primary px-3 py-1.5 text-sm font-medium text-primary-foreground hover:opacity-90 disabled:opacity-50"
        >
          {salvando ? "Salvando…" : editando ? "Salvar alterações" : "Criar conta"}
        </button>
        <button type="button" onClick={onCancelar} className="rounded-lg border border-border px-3 py-1.5 text-sm text-muted-foreground hover:bg-muted">
          Cancelar
        </button>
      </div>
    </form>
  );
}
