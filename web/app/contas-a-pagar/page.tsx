import { Suspense } from "react";
import { cookies } from "next/headers";
import { redirect } from "next/navigation";
import Link from "next/link";
import { ArrowLeft, Receipt } from "lucide-react";
import { buscarNaApi, getMe } from "@/lib/api";
import { dataValida } from "@/lib/datas";
import {
  Sidebar,
  SidebarContent,
  SidebarInset,
} from "@/components/ui/sidebar";
import { Header } from "@/components/header";
import { SkipLink } from "@/components/SkipLink";
import { KitBoot } from "@/components/KitBoot";
import { ContasAPagarClient, type ContaAPagarItem } from "@/components/ContasAPagarClient";

type ParamsBusca = Record<string, string | string[] | undefined>;

type FiltrosContas = {
  pago?: boolean;
  vencimentoDe?: string;
  vencimentoAte?: string;
};

function valorUnico(params: ParamsBusca, chave: string): string | undefined {
  const valor = params[chave];
  return Array.isArray(valor) ? valor[0] : valor;
}

function filtrosDaBusca(params: ParamsBusca): FiltrosContas {
  const pago = valorUnico(params, "pago");
  const vencimentoDe = valorUnico(params, "vencimentoDe");
  const vencimentoAte = valorUnico(params, "vencimentoAte");

  return {
    pago: pago === "true" ? true : pago === "false" ? false : undefined,
    vencimentoDe: dataValida(vencimentoDe) ? vencimentoDe : undefined,
    vencimentoAte: dataValida(vencimentoAte) ? vencimentoAte : undefined,
  };
}

async function getContasAPagar(filtros: FiltrosContas): Promise<ContaAPagarItem[] | null> {
  const token = (await cookies()).get("sess")?.value;

  const params = new URLSearchParams();
  if (filtros.pago !== undefined) params.set("pago", String(filtros.pago));
  if (filtros.vencimentoDe) params.set("vencimentoDe", filtros.vencimentoDe);
  if (filtros.vencimentoAte) params.set("vencimentoAte", filtros.vencimentoAte);

  return buscarNaApi(`/api/contas-a-pagar?${params}`, token);
}

async function ListaContasAPagar({ searchParams }: { searchParams: Promise<ParamsBusca> }) {
  const contas = await getContasAPagar(filtrosDaBusca(await searchParams));
  // null é só sessão inválida (expirou entre as chamadas); API fora do ar lança e cai no error.tsx.
  if (!contas) {
    redirect("/login?expirada=1");
  }

  return <ContasAPagarClient contasIniciais={contas} />;
}

export default async function ContasAPagarPage({
  searchParams,
}: {
  searchParams: Promise<ParamsBusca>;
}) {
  const usuario = await getMe();
  if (!usuario) {
    redirect("/login?expirada=1");
  }

  return (
    <Sidebar>
      <SkipLink />
      <SidebarContent role={usuario.role} />
      <SidebarInset>
        <div className="flex h-dvh w-full overflow-hidden bg-background text-foreground">
          <div className="flex min-w-0 flex-1 flex-col overflow-hidden">
            <Header titulo="Contas a Pagar" />

            <main
              id="main-content"
              className="min-h-0 flex-1 overflow-y-auto p-4 sm:p-6"
            >
              <div className="mx-auto flex w-full max-w-7xl flex-col gap-7 lg:gap-[2.618rem]">
                {/* Cabeçalho no mesmo padrão das outras páginas (ex.: Lançamentos) */}
                <section
                  className="hero relative overflow-hidden rounded-2xl border border-border/70 bg-card p-5 sm:p-[1.618rem]"
                  data-enter
                  data-screen="free"
                  aria-labelledby="hero-contas-h"
                >
                  {/* Brilho sutil da paleta no canto superior direito */}
                  <div
                    aria-hidden="true"
                    className="pointer-events-none absolute -right-24 -top-24 h-64 w-64 rounded-full bg-primary/15 blur-3xl"
                  />

                  <div className="flex w-full flex-col gap-6 lg:flex-row lg:items-center lg:justify-between">
                    <div className="min-w-0 flex-1 max-w-2xl">
                      <div className="flex flex-wrap items-center gap-2">
                        <Link
                          href="/"
                          className="inline-flex items-center gap-1.5 rounded-full border border-border bg-background/70 px-3 py-1 text-xs font-medium text-muted-foreground transition-colors hover:border-ring hover:text-foreground"
                        >
                          <ArrowLeft className="h-3 w-3" />
                          <span>Visão geral</span>
                        </Link>

                        <span className="inline-flex items-center gap-1.5 rounded-full border border-border/60 bg-background/40 px-3 py-1 text-xs font-medium text-muted-foreground">
                          <Receipt className="h-3 w-3 text-primary" />
                          <span>Boletos, faturas e contas fixas</span>
                        </span>
                      </div>

                      {/* Razão tipográfica 1.618rem (título) : 0.9375rem (subtítulo) */}
                      <h1
                        id="hero-contas-h"
                        className="text-[1.618rem] font-semibold leading-tight tracking-tight text-foreground"
                      >
                        Contas a Pagar
                      </h1>

                      <p className="max-w-[55ch] text-[0.9375rem] leading-relaxed text-muted-foreground">
                        Compromissos futuros, boletos e faturas importadas. Dê
                        baixa quando pagar e acompanhe o que vence nos próximos
                        dias.
                      </p>
                    </div>
                  </div>
                </section>

                <Suspense
                  fallback={
                    <div className="text-sm text-muted-foreground">
                      Carregando contas a pagar...
                    </div>
                  }
                >
                  <ListaContasAPagar searchParams={searchParams} />
                </Suspense>

                {/* motion.js/moments.js só DEPOIS da hidratação deste segmento */}
                <KitBoot />
              </div>
            </main>
          </div>
        </div>
      </SidebarInset>
    </Sidebar>
  );
}
