/** Id que pode entrar numa URL da API. O tipo não basta: server action recebe qualquer valor. */
export function idValido(id: unknown): id is number {
  return Number.isSafeInteger(id) && (id as number) > 0;
}
