import { encaminharParaApi } from "@/lib/bff";

/** Faturas de cartão do usuário (total, itens, quantos pagos). */
export async function GET() {
  return encaminharParaApi("/api/faturas-cartao");
}
