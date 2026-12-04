-- Dedupe por descricao + ocorrencia no staging (PR D).
-- O backfill das linhas antigas fica na V25 (Java), que usa a mesma normalizacao do
-- Deduplicador; nao usar digest() aqui sem pgcrypto habilitado.
ALTER TABLE importacao_item
  ADD COLUMN ocorrencia_dedupe INT NOT NULL DEFAULT 0,
  ADD COLUMN chave_dedupe VARCHAR(64);
