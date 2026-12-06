import type { NextConfig } from "next";

/**
 * CSP estática: o nonce obriga toda página a renderizar por requisição e não funciona com o shell
 * estático (PPR) que o cacheComponents habilita. Por isso 'unsafe-inline' em script (dados do RSC que o Next injeta no HTML) e
 * em style (atributos style, Radix, gráficos). O resto é fechado: nada de script, conexão, imagem
 * ou frame de outra origem. O login do Google é navegação por link, fora do form-action.
 */
export function politicaCsp(desenvolvimento: boolean): string {
  return [
    "default-src 'self'",
    // eval e websocket só no `next dev` (React e HMR)
    `script-src 'self' 'unsafe-inline'${desenvolvimento ? " 'unsafe-eval'" : ""}`,
    "style-src 'self' 'unsafe-inline'",
    "img-src 'self' data:",
    "font-src 'self'",
    `connect-src 'self'${desenvolvimento ? " ws: wss:" : ""}`,
    "object-src 'none'",
    "frame-src 'none'",
    "base-uri 'self'",
    "form-action 'self'",
    "frame-ancestors 'none'",
  ].join("; ");
}

export const cabecalhosSeguranca = [
  {
    key: "Content-Security-Policy",
    value: politicaCsp(process.env.NODE_ENV === "development"),
  },
  { key: "X-Content-Type-Options", value: "nosniff" },
  { key: "X-Frame-Options", value: "DENY" },
  { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
  { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=()" },
  {
    key: "Strict-Transport-Security",
    value: "max-age=63072000; includeSubDomains; preload",
  },
];

const nextConfig: NextConfig = {
  cacheComponents: true,
  partialPrefetching: true,
  headers() {
    return [{ source: "/:path*", headers: cabecalhosSeguranca }];
  },
};

export default nextConfig;
