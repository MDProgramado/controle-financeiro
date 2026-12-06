import { respostaErroBff } from "./bff-helpers";

type ComCabecalhos = { headers: Pick<Headers, "get"> };

/** Proxies podem encadear valores ("a, b"); o primeiro é o que o navegador usou. */
function primeiro(valor: string | null): string | null {
  return valor?.split(",")[0].trim() || null;
}

function mesmaOrigem({ headers }: ComCabecalhos): boolean {
  const site = headers.get("sec-fetch-site");
  // O fetch da própria tela manda sempre same-origin. "none" (URL digitada, favorito, extensão)
  // não é como o app grava, e "same-site" incluiria outro subdomínio: os dois são recusados.
  if (site) return site === "same-origin";

  // Navegador antigo ou acesso HTTP pela rede local: sem Sec-Fetch-Site, mas com Origin.
  const origin = headers.get("origin");
  const host = primeiro(headers.get("x-forwarded-host")) ?? headers.get("host");
  if (!origin || !host) return false;
  try {
    const url = new URL(origin);
    const proto = primeiro(headers.get("x-forwarded-proto")) ?? url.protocol.slice(0, -1);
    return url.origin === new URL(`${proto}://${host}`).origin;
  } catch {
    return false;
  }
}

/**
 * Defesa contra CSRF em rota que altera dados, além do cookie SameSite=Lax: devolve o 403 pronto ou
 * `null` quando a requisição veio do próprio app.
 *
 * Sem Sec-Fetch-Site e sem Origin também recusa: todo navegador manda Origin em método de escrita,
 * então só clientes fora do navegador (curl, scripts) caem aqui, e eles podem informar o Origin.
 */
export function exigirMesmaOrigem(request: ComCabecalhos): Response | null {
  return mesmaOrigem(request) ? null : respostaErroBff(403, "Origem não permitida");
}
