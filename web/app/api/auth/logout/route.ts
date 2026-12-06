import { cookies } from "next/headers";
import { urlApiServidor } from "@/lib/api-url";
import { exigirMesmaOrigem } from "@/lib/origem";

/**
 * Encerra a sessão: pede à API para revogar o token (o JWT deixa de valer na hora, inclusive uma
 * cópia roubada) e apaga o cookie httpOnly "sess". Se a API não responder, o cookie sai mesmo
 * assim: sair nunca falha para o usuário.
 */
export async function POST(request: Request) {
  const recusa = exigirMesmaOrigem(request);
  if (recusa) return recusa;

  const cookieStore = await cookies(); // Next 16: acesso SOMENTE assíncrono
  const token = cookieStore.get("sess")?.value;
  const apiUrl = urlApiServidor();
  if (token && apiUrl) {
    try {
      await fetch(`${apiUrl}/api/auth/logout`, {
        method: "POST",
        headers: { Authorization: `Bearer ${token}` },
        cache: "no-store",
        signal: AbortSignal.timeout(5000),
      });
    } catch {
      // Revogação é melhor esforço; o cookie sai de qualquer forma.
    }
  }
  cookieStore.delete("sess");
  return Response.json({ ok: true });
}
