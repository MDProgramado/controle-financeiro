-- Dedupe da importacao por usuario (nao por empresa).
-- Dois usuarios da mesma empresa podem importar o mesmo PDF / ter a mesma chave de lancamento.

ALTER TABLE importacao_documento
  DROP CONSTRAINT IF EXISTS importacao_documento_empresa_id_hash_sha256_key;

CREATE UNIQUE INDEX uk_importacao_documento_empresa_usuario_hash
  ON importacao_documento (empresa_id, usuario_id, hash_sha256);

DROP INDEX IF EXISTS idx_lanc_dedupe;

CREATE UNIQUE INDEX idx_lanc_dedupe
  ON lancamento (empresa_id, usuario_id, chave_dedupe)
  WHERE chave_dedupe IS NOT NULL;
