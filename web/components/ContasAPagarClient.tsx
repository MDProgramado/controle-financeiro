"use client";

import { useMemo, useState } from "react";
import { useRouter } from "next/navigation";
import { CheckCircle2, Clock, AlertTriangle, Search } from "lucide-react";
import { centavosDeString } from "@/lib/money";
import { formatarBRL } from "@/lib/format";
import { ContaAPagarForm, type ContaEmEdicao } from "@/components/ContaAPagarForm";
import { FaturasCartao } from "@/components/FaturasCartao";
import { ContasFixas } from "@/components/ContasFixas";
import { LembreteWhatsapp } from "@/components/LembreteWhatsapp";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";

export interface ContaAPagarItem {
  id: string;
  descricao: string;
  valor: number;
  dataVencimento: string | null;
  status: "PENDENTE" | "PAGO" | "VENCIDO";
  categoriaNome?: string;
  categoriaId?: number | null;
  faturaId?: number | null;
  parcelaAtual?: number | null;
  parcelaTotal?: number | null;
  origem?: string;
}

interface ContasAPagarClientProps {
  contasIniciais: ContaAPagarItem[];
}

export function ContasAPagarClient({ contasIniciais }: ContasAPagarClientProps) {
  const router = useRouter();
  const [statusFiltro, setStatusFiltro] = useState<string>("TODOS");
  const [busca, setBusca] = useState("");
  const [pagandoId, setPagandoId] = useState<string | null>(null);
  const [estornandoId, setEstornandoId] = useState<string | null>(null);
  const [excluindoId, setExcluindoId] = useState<string | null>(null);
  const [formulario, setFormulario] = useState<{ conta: ContaEmEdicao | null } | null>(null);
  const [versao, setVersao] = useState(0);

  const atualizar = () => {
    setFormulario(null);
    setVersao((v) => v + 1);
    router.refresh();
  };
  const [erroBaixa, setErroBaixa] = useState<string | null>(null);

  const contasFiltradas = useMemo(() => {
    return contasIniciais.filter((conta) => {
      if (statusFiltro !== "TODOS" && conta.status !== statusFiltro) {
        return false;
      }
      if (busca.trim()) {
        const termo = busca.toLowerCase();
        const bateDesc = conta.descricao.toLowerCase().includes(termo);
        const bateCat = (conta.categoriaNome || "").toLowerCase().includes(termo);
        if (!bateDesc && !bateCat) return false;
      }
      return true;
    });
  }, [contasIniciais, statusFiltro, busca]);

  // Totais em centavos (BigInt): somar valores em ponto flutuante perde centavos.
  const totais = useMemo(() => {
    const zero = BigInt(0);
    return contasIniciais.reduce(
      (acc, item) => {
        const centavos = centavosDeString(String(item.valor)) ?? zero;
        if (item.status === "PAGO") acc.pago += centavos;
        else if (item.status === "VENCIDO") acc.vencido += centavos;
        else acc.pendente += centavos;
        return acc;
      },
      { pendente: zero, vencido: zero, pago: zero }
    );
  }, [contasIniciais]);

  const valorDaConta = (valor: number) =>
    formatarBRL(centavosDeString(String(valor)) ?? BigInt(0));

  // "YYYY-MM-DD" -> "DD/MM/YYYY" sem passar por Date (que interpreta em UTC/fuso local).
  const formatarData = (data: string | null) => {
    if (!data) return "—";
    const [ano, mes, dia] = data.slice(0, 10).split("-");
    return ano && mes && dia ? `${dia}/${mes}/${ano}` : data;
  };

  const mensagemDeErro = async (res: Response, padrao: string) => {
    try {
      const dados = (await res.json()) as { detail?: string; erro?: string };
      return dados?.detail ?? dados?.erro ?? padrao;
    } catch {
      return padrao;
    }
  };

  const handleDarBaixa = async (id: string) => {
    setErroBaixa(null);
    try {
      setPagandoId(id);
      // Sem data: o backend usa hoje em America/Sao_Paulo. toISOString() é UTC e, depois das
      // 21h em São Paulo, já seria o dia seguinte.
      const res = await fetch(`/api/contas-a-pagar/${id}/pagar`, {
        method: "PATCH",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({}),
      });

      if (!res.ok) {
        throw new Error(await mensagemDeErro(res, "Não foi possível dar baixa na conta."));
      }

      atualizar();
    } catch (err) {
      setErroBaixa(
        err instanceof Error ? err.message : "Erro ao dar baixa.",
      );
    } finally {
      setPagandoId(null);
    }
  };

  const handleExcluir = async (conta: ContaAPagarItem) => {
    if (!window.confirm(`Excluir a conta "${conta.descricao}"?`)) return;
    setErroBaixa(null);
    setExcluindoId(conta.id);
    try {
      const res = await fetch(`/api/contas-a-pagar/${conta.id}`, { method: "DELETE" });
      if (!res.ok) {
        throw new Error(await mensagemDeErro(res, "Não foi possível excluir a conta."));
      }
      atualizar();
    } catch (err) {
      setErroBaixa(err instanceof Error ? err.message : "Erro ao excluir a conta.");
    } finally {
      setExcluindoId(null);
    }
  };

  const handleDesfazerBaixa = async (id: string) => {
    setErroBaixa(null);
    try {
      setEstornandoId(id);
      const res = await fetch(`/api/contas-a-pagar/${id}/estornar`, { method: "POST" });
      if (!res.ok) {
        throw new Error(await mensagemDeErro(res, "Não foi possível desfazer a baixa."));
      }
      atualizar();
    } catch (err) {
      setErroBaixa(err instanceof Error ? err.message : "Erro ao desfazer a baixa.");
    } finally {
      setEstornandoId(null);
    }
  };

  return (
    <div className="space-y-6">
      {erroBaixa && (
        <p
          role="alert"
          className="rounded-lg border border-destructive/30 bg-destructive/10 p-3 text-sm text-destructive"
        >
          {erroBaixa}
        </p>
      )}

      <div className="flex justify-end">
        <button
          type="button"
          onClick={() => setFormulario({ conta: null })}
          className="rounded-lg bg-primary px-3 py-1.5 text-sm font-medium text-primary-foreground hover:opacity-90"
        >
          Nova conta
        </button>
      </div>

      {formulario && (
        <ContaAPagarForm
          key={formulario.conta?.id ?? "nova"}
          conta={formulario.conta}
          onSalvo={atualizar}
          onCancelar={() => setFormulario(null)}
        />
      )}

      <FaturasCartao versao={versao} onAlterado={atualizar} />

      <ContasFixas onAlterado={() => router.refresh()} />

      <LembreteWhatsapp />

      {/* Cards de Resumo */}
      <div className="grid gap-4 md:grid-cols-3">
        <div className="rounded-xl border border-border bg-card p-5">
          <div className="flex items-center justify-between text-xs font-medium text-muted-foreground">
            <span>A Vencer (Pendente)</span>
            <Clock className="h-4 w-4 text-amber-500" />
          </div>
          <p className="mt-2 text-2xl font-bold text-foreground">
            {formatarBRL(totais.pendente)}
          </p>
        </div>

        <div className="rounded-xl border border-border bg-card p-5">
          <div className="flex items-center justify-between text-xs font-medium text-muted-foreground">
            <span>Vencidas</span>
            <AlertTriangle className="h-4 w-4 text-destructive" />
          </div>
          <p className="mt-2 text-2xl font-bold text-destructive">
            {formatarBRL(totais.vencido)}
          </p>
        </div>

        <div className="rounded-xl border border-border bg-card p-5">
          <div className="flex items-center justify-between text-xs font-medium text-muted-foreground">
            <span>Pagas</span>
            <CheckCircle2 className="h-4 w-4 text-emerald-500" />
          </div>
          <p className="mt-2 text-2xl font-bold text-emerald-500">
            {formatarBRL(totais.pago)}
          </p>
        </div>
      </div>

      {/* Barra de Filtros */}
      <div className="flex flex-col gap-3 rounded-xl border border-border bg-card p-4 sm:flex-row sm:items-center sm:justify-between">
        <div className="relative flex-1">
          <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
          <input
            type="text"
            value={busca}
            onChange={(e) => setBusca(e.target.value)}
            placeholder="Buscar por descrição ou categoria…"
            className="h-9 w-full rounded-lg border border-input bg-background pl-9 pr-3 text-sm text-foreground placeholder:text-muted-foreground focus:outline-none focus:ring-2 focus:ring-ring"
          />
        </div>

        <select
          value={statusFiltro}
          onChange={(e) => setStatusFiltro(e.target.value)}
          className="h-9 rounded-lg border border-input bg-background px-3 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-ring"
        >
          <option value="TODOS">Todos os status</option>
          <option value="PENDENTE">Pendentes</option>
          <option value="VENCIDO">Vencidas</option>
          <option value="PAGO">Pagas</option>
        </select>
      </div>

      {/* Tabela */}
      <div className="w-full overflow-x-auto">
        <div className="rounded-xl border border-border bg-card min-w-0">
          <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Descrição</TableHead>
              <TableHead>Categoria</TableHead>
              <TableHead>Vencimento</TableHead>
              <TableHead>Status</TableHead>
              <TableHead className="text-right">Valor</TableHead>
              <TableHead className="text-right">Ação</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {contasFiltradas.length === 0 ? (
              <TableRow>
                <TableCell
                  colSpan={6}
                  className="py-10 text-center text-sm text-muted-foreground"
                >
                  Nenhuma conta encontrada para os filtros selecionados.
                </TableCell>
              </TableRow>
            ) : (
              contasFiltradas.map((conta) => (
                <TableRow key={conta.id}>
                  <TableCell className="font-medium px-4">{conta.descricao}</TableCell>
                  <TableCell className="text-muted-foreground px-4">
                    {conta.categoriaNome || "—"}
                  </TableCell>
                  <TableCell className="px-4">
                    {formatarData(conta.dataVencimento)}
                  </TableCell>
                  <TableCell className="px-4">
                    <span
                      className={`inline-flex items-center rounded-full px-2.5 py-0.5 text-xs font-medium ${
                        conta.status === "PAGO"
                          ? "bg-emerald-500/10 text-emerald-500"
                          : conta.status === "VENCIDO"
                          ? "bg-destructive/10 text-destructive"
                          : "bg-amber-500/10 text-amber-500"
                      }`}
                    >
                      {conta.status === "PAGO"
                        ? "Pago"
                        : conta.status === "VENCIDO"
                        ? "Vencido"
                        : "Pendente"}
                    </span>
                  </TableCell>
                  <TableCell className="text-right font-semibold px-4">
                    {valorDaConta(conta.valor)}
                  </TableCell>
                  <TableCell className="text-right px-4">
                    {conta.status !== "PAGO" ? (
                      <div className="flex justify-end gap-2">
                      {(conta.origem === "MANUAL" || conta.origem === "RECORRENTE") && (
                      <>
                      <button
                        type="button"
                        onClick={() => setFormulario({ conta })}
                        className="rounded-lg border border-border px-3 py-1.5 text-xs font-medium text-muted-foreground hover:bg-muted"
                      >
                        Editar
                      </button>
                      <button
                        type="button"
                        disabled={excluindoId === conta.id}
                        onClick={() => handleExcluir(conta)}
                        className="rounded-lg border border-destructive/40 px-3 py-1.5 text-xs font-medium text-destructive hover:bg-destructive/10 disabled:opacity-50"
                      >
                        {excluindoId === conta.id ? "Excluindo…" : "Excluir"}
                      </button>
                      </>
                      )}
                      <button
                        type="button"
                        disabled={pagandoId === conta.id}
                        onClick={() => handleDarBaixa(conta.id)}
                        className="rounded-lg bg-primary px-3 py-1.5 text-xs font-medium text-primary-foreground transition-opacity hover:opacity-90 disabled:opacity-50"
                      >
                        {pagandoId === conta.id ? "Baixando…" : "Dar baixa"}
                      </button>
                      </div>
                    ) : (
                      <button
                        type="button"
                        disabled={estornandoId === conta.id}
                        onClick={() => handleDesfazerBaixa(conta.id)}
                        className="rounded-lg border border-border px-3 py-1.5 text-xs font-medium text-muted-foreground transition-colors hover:bg-muted disabled:opacity-50"
                      >
                        {estornandoId === conta.id ? "Desfazendo…" : "Desfazer baixa"}
                      </button>
                    )}
                  </TableCell>
                </TableRow>
              ))
            )}
          </TableBody>
        </Table>
      </div>
    </div>
  </div>
  );
}
