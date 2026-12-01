"use client";

import Link from "next/link";
import { useEffect } from "react";

/**
 * Erro ao montar uma página (ex.: a API demorou no cold start da Render ou respondeu 5xx). Antes
 * qualquer falha virava "Sua sessão expirou" e mandava para o login; agora o usuário continua
 * logado e pode tentar de novo.
 *
 * {@code retry} (Next 16.3+) busca a página de novo no servidor; {@code reset} só re-renderizaria
 * o mesmo resultado com erro e nunca se recuperaria.
 */
export default function ErroDaPagina({ error, retry }: { error: unknown; retry: () => void }) {
  useEffect(() => {
    // Só o digest: em produção a mensagem vem genérica e pode ter detalhe interno.
    const digest =
      error instanceof Error ? ((error as Error & { digest?: string }).digest ?? "") : "";
    console.error("Erro ao carregar a página", digest);
  }, [error]);

  return (
    <main
      id="main-content"
      className="flex min-h-dvh items-center justify-center bg-background p-6 text-foreground"
    >
      <section
        role="alert"
        className="w-full max-w-md space-y-4 rounded-2xl border border-border/70 bg-card p-6 text-center"
      >
        <h1 className="text-lg font-semibold">Não foi possível carregar agora</h1>
        <p className="text-sm text-muted-foreground">
          Algo deu errado ao carregar esta página; o servidor pode estar instável. Seus dados
          estão seguros. Tente de novo em alguns segundos.
        </p>
        <div className="flex flex-wrap justify-center gap-2">
          <button
            type="button"
            onClick={() => retry()}
            className="rounded-lg bg-primary px-4 py-2 text-sm font-medium text-primary-foreground hover:bg-primary/90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            Tentar de novo
          </button>
          <Link
            href="/"
            className="rounded-lg border border-border px-4 py-2 text-sm font-medium hover:bg-accent/50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            Ir para a visão geral
          </Link>
        </div>
      </section>
    </main>
  );
}
