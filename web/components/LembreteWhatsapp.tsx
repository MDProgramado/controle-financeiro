"use client";

import { useEffect, useState } from "react";

type Preferencia = { disponivel: boolean; ativo: boolean; telefone: string | null };

/**
 * Opt-in do lembrete de vencimento pelo WhatsApp (desligado por padrão). Sem telefone verificado,
 * só explica o que falta. O usuário vem do token na API; nada de id no corpo.
 */
export function LembreteWhatsapp() {
  const [preferencia, setPreferencia] = useState<Preferencia | null>(null);
  const [falhaAoCarregar, setFalhaAoCarregar] = useState(false);
  const [salvando, setSalvando] = useState(false);
  const [erro, setErro] = useState<string | null>(null);

  useEffect(() => {
    let ativo = true;
    fetch("/api/whatsapp/lembrete", { cache: "no-store" })
      .then((r) => (r.ok ? (r.json() as Promise<Preferencia>) : null))
      .then((p) => {
        if (!ativo) return;
        setPreferencia(p);
        setFalhaAoCarregar(p === null);
      })
      .catch(() => {
        if (ativo) setFalhaAoCarregar(true);
      });
    return () => {
      ativo = false;
    };
  }, []);

  if (!preferencia) {
    return falhaAoCarregar ? (
      <p role="status" className="text-xs text-muted-foreground">
        Não foi possível carregar a preferência do lembrete no WhatsApp.
      </p>
    ) : null;
  }

  const alternar = async () => {
    setErro(null);
    setSalvando(true);
    try {
      const res = await fetch("/api/whatsapp/lembrete", {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ ativo: !preferencia.ativo }),
      });
      if (!res.ok) {
        let mensagem = "Não foi possível salvar a preferência.";
        try {
          const dados = (await res.json()) as { detail?: string; erro?: string };
          mensagem = dados.detail ?? dados.erro ?? mensagem;
        } catch {
          // mantém a mensagem padrão
        }
        setErro(mensagem);
        // 409: o telefone deixou de estar verificado; recarrega o estado real.
        if (res.status === 409) {
          setPreferencia({ disponivel: false, ativo: false, telefone: null });
        }
        return;
      }
      setPreferencia((await res.json()) as Preferencia);
    } catch {
      setErro("Não foi possível salvar a preferência.");
    } finally {
      setSalvando(false);
    }
  };

  return (
    <section
      aria-labelledby="titulo-lembrete-whatsapp"
      className="rounded-xl border border-border bg-card p-4 text-sm"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <h2 id="titulo-lembrete-whatsapp" className="font-semibold text-foreground">
            Lembrete no WhatsApp
          </h2>
          <p id="descricao-lembrete-whatsapp" className="text-xs text-muted-foreground">
            {preferencia.disponivel
              ? `Todo dia às 9h, se houver contas vencidas ou vencendo nos próximos dias, avisamos no ${preferencia.telefone ?? "seu número"}.`
              : "Vincule e verifique um número de WhatsApp para receber lembretes de vencimento."}
          </p>
        </div>
        {preferencia.disponivel && (
          <label className="flex items-center gap-2 text-xs font-medium">
            <input
              type="checkbox"
              role="switch"
              checked={preferencia.ativo}
              disabled={salvando}
              onChange={() => void alternar()}
              aria-labelledby="titulo-lembrete-whatsapp"
              aria-describedby="descricao-lembrete-whatsapp"
              className="h-4 w-4 accent-primary"
            />
            <span aria-hidden="true">{preferencia.ativo ? "Ligado" : "Desligado"}</span>
          </label>
        )}
      </div>
      {erro && (
        <p role="alert" className="mt-2 text-xs text-destructive">
          {erro}
        </p>
      )}
    </section>
  );
}
