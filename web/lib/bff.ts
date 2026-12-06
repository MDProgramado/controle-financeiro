import { cookies, headers as cabecalhosDaRequisicao } from "next/headers";
import { urlApiServidor } from "./api-url";
import { API_TIMEOUT_MS, respostaErroBff, urlApiSegura } from "./bff-helpers";
import { exigirMesmaOrigem } from "./origem";

type EncaminharOptions = {
  method?: string;
  body?: BodyInit | null;
  contentType?: string | null;
  headers?: Record<string, string>;
  query?: Record<string, string | string[] | undefined> | URLSearchParams;
  limparCookieEm401?: boolean;
  timeoutMs?: number;
};

export async function encaminharParaApi(
  caminho: string,
  options: EncaminharOptions = {},
): Promise<Response> {
  // Ponto único: toda rota BFF que altera dados passa por aqui (login e logout checam na rota).
  const metodo = options.method ?? "GET";
  if (metodo !== "GET") {
    const recusa = exigirMesmaOrigem({ headers: await cabecalhosDaRequisicao() });
    if (recusa) return recusa;
  }

  const caminhoSeguro = urlApiSegura(caminho);
  if (!caminhoSeguro) {
    return respostaErroBff(403, "Rota não permitida");
  }

  const apiUrl = urlApiServidor();
  if (!apiUrl) {
    return respostaErroBff(503, "API não configurada");
  }

  const token = (await cookies()).get("sess")?.value;
  if (!token) {
    return respostaErroBff(401, "Sessão expirada");
  }

  const url = new URL(caminhoSeguro, apiUrl);
  const query = options.query;
  if (query instanceof URLSearchParams) {
    query.forEach((valor, chave) => url.searchParams.append(chave, valor));
  } else {
    for (const [chave, valor] of Object.entries(query ?? {})) {
      if (Array.isArray(valor)) {
        valor.forEach((item) => url.searchParams.append(chave, item));
      } else if (valor !== undefined) {
        url.searchParams.set(chave, valor);
      }
    }
  }

  try {
    const headers: Record<string, string> = { Authorization: `Bearer ${token}` };
    if (options.contentType) {
      headers["Content-Type"] = options.contentType;
    } else if (options.contentType !== null && typeof options.body === "string") {
      headers["Content-Type"] = "application/json";
    }

    const resposta = await fetch(url, {
      method: metodo,
      headers: { ...headers, ...options.headers },
      body: options.body,
      signal: AbortSignal.timeout(options.timeoutMs ?? API_TIMEOUT_MS),
      cache: "no-store",
    });

    if (resposta.status === 401 && options.limparCookieEm401) {
      (await cookies()).delete("sess");
    }

    const respostaHeaders = {
      "content-type": resposta.headers.get("content-type") ?? "application/json",
      "cache-control": "no-store",
    };

    if (resposta.status === 204) {
      return new Response(null, { status: 204, headers: respostaHeaders });
    }

    return new Response(resposta.body, {
      status: resposta.status,
      headers: respostaHeaders,
    });
  } catch (erro) {
    if (
      erro instanceof Error &&
      (erro.name === "TimeoutError" || erro.name === "AbortError")
    ) {
      return respostaErroBff(
        504,
        "O serviço demorou para responder. Tente novamente em instantes.",
      );
    }
    return respostaErroBff(502, "Não foi possível conectar à API");
  }
}
