"use client"

import { useMemo, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select"
import { Markdown } from "./markdown"
import { criarContaAPagar } from "@/lib/ai/chat-service"
import type { PropostaContaAPagar } from "@/lib/ai/types"
import type { CategoriaDisponivel } from "@/lib/api-client"

type EstadoConta = {
  conta: PropostaContaAPagar
  categoriaId: string | null
  status: "pendente" | "criada" | "cancelada"
}

const MOEDA = new Intl.NumberFormat("pt-BR", { style: "currency", currency: "BRL" })

function normalizar(texto: string): string {
  return texto
    .normalize("NFD")
    .replace(/[̀-ͯ]/g, "")
    .trim()
    .toLowerCase()
}

/** "2026-12-10" → "10/12/2026", sem passar por Date (fuso do navegador). */
function dataBr(iso: string): string {
  const [ano, mes, dia] = iso.split("-")
  return `${dia}/${mes}/${ano}`
}

/**
 * Card de confirmação das contas a pagar propostas pela IA. Nada é gravado sem o clique: cada
 * conta vira um POST /api/contas-a-pagar com a categoria de SAÍDA escolhida aqui. Conta já
 * criada fica marcada, então repetir "Criar todas" depois de uma falha não duplica.
 */
export function CartaoContasPropostas({
  texto,
  contas,
  categorias,
  onConcluido,
  onErro,
}: {
  texto: string
  contas: PropostaContaAPagar[]
  categorias: CategoriaDisponivel[]
  onConcluido: (mensagem: string) => void
  onErro: (mensagem: string) => void
}) {
  const saidas = useMemo(() => categorias.filter((c) => c.tipo === "SAIDA"), [categorias])
  const [estados, setEstados] = useState<EstadoConta[]>(() =>
    contas.map((conta) => ({ conta, categoriaId: null, status: "pendente" })),
  )
  const [salvando, setSalvando] = useState(false)
  // Trava síncrona: cada conta é um POST não idempotente; dois cliques rápidos não podem criar duas.
  const emAndamento = useRef(false)

  // Categoria sugerida pela IA, se existir entre as de saída; o usuário pode trocar.
  const categoriaDe = (e: EstadoConta): string | null => {
    if (e.categoriaId) return e.categoriaId
    const sugestao = e.conta.categoriaSugerida
    if (!sugestao) return null
    const achada = saidas.find((c) => normalizar(c.nome) === normalizar(sugestao))
    return achada ? String(achada.id) : null
  }

  const pendentes = estados.filter((e) => e.status === "pendente")

  const criar = async (indices: number[]) => {
    if (emAndamento.current) return
    const alvos = indices.filter((i) => estados[i].status === "pendente")
    if (alvos.length === 0) return
    if (alvos.some((i) => !categoriaDe(estados[i]))) {
      onErro("Escolha a categoria de cada conta antes de criar.")
      return
    }
    emAndamento.current = true
    setSalvando(true)
    let criadas = 0
    try {
      for (const i of alvos) {
        await criarContaAPagar({
          descricao: estados[i].conta.descricao,
          valor: estados[i].conta.valor,
          vencimento: estados[i].conta.vencimento,
          categoriaId: Number(categoriaDe(estados[i])),
        })
        criadas++
        setEstados((atual) =>
          atual.map((e, j) => (j === i ? { ...e, status: "criada" } : e)),
        )
      }
      onConcluido(
        criadas === 1 ? "Conta a pagar criada" : `${criadas} contas a pagar criadas`,
      )
    } catch (e) {
      // As já criadas ficam marcadas (repetir não duplica) e registradas no chat.
      if (criadas > 0) {
        onConcluido(
          criadas === 1 ? "1 conta a pagar criada" : `${criadas} contas a pagar criadas`,
        )
      }
      onErro(e instanceof Error ? e.message : "Não foi possível criar a conta a pagar.")
    } finally {
      emAndamento.current = false
      setSalvando(false)
    }
  }

  const cancelar = () => {
    setEstados((atual) =>
      atual.map((e) => (e.status === "pendente" ? { ...e, status: "cancelada" } : e)),
    )
    onConcluido("Conta a pagar cancelada")
  }

  return (
    <div className="w-full max-w-full min-w-0 rounded-lg bg-muted p-3 text-sm text-foreground">
      <Markdown>{texto}</Markdown>
      <ul className="mt-3 space-y-3">
        {estados.map((e, i) => (
          <li
            key={i}
            className="rounded-md border border-border/50 bg-card/50 p-3"
          >
            <div className="flex flex-wrap items-baseline justify-between gap-2">
              <span className="font-medium">{e.conta.descricao}</span>
              <span className="font-medium">{MOEDA.format(e.conta.valor)}</span>
            </div>
            <p className="text-xs text-muted-foreground">
              Vence em {dataBr(e.conta.vencimento)}
            </p>
            {e.status === "pendente" ? (
              <div className="mt-2 flex flex-wrap items-center gap-2">
                <Select
                  value={categoriaDe(e) ?? undefined}
                  onValueChange={(valor) =>
                    setEstados((atual) =>
                      atual.map((x, j) => (j === i ? { ...x, categoriaId: valor } : x)),
                    )
                  }
                  disabled={salvando}
                >
                  <SelectTrigger
                    className="h-8 min-w-0 flex-1 text-xs"
                    aria-label={`Categoria de ${e.conta.descricao}`}
                  >
                    <SelectValue placeholder="Escolha a categoria" />
                  </SelectTrigger>
                  <SelectContent>
                    {saidas.map((c) => (
                      <SelectItem key={c.id} value={String(c.id)}>
                        {c.nome}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
                {estados.length > 1 && (
                  <Button
                    size="sm"
                    variant="outline"
                    disabled={salvando}
                    onClick={() => void criar([i])}
                    aria-label={`Criar ${e.conta.descricao}`}
                  >
                    Criar
                  </Button>
                )}
              </div>
            ) : (
              <p className="mt-2 text-xs text-muted-foreground" role="status">
                {e.status === "criada" ? "Criada" : "Cancelada"}
              </p>
            )}
          </li>
        ))}
      </ul>
      {pendentes.length > 0 && (
        <div className="mt-3 flex flex-wrap gap-2">
          <Button
            size="sm"
            disabled={salvando}
            onClick={() => void criar(estados.map((_, i) => i))}
          >
            {estados.length > 1 ? "Criar todas" : "Criar conta"}
          </Button>
          <Button size="sm" variant="outline" disabled={salvando} onClick={cancelar}>
            Cancelar
          </Button>
        </div>
      )}
    </div>
  )
}
