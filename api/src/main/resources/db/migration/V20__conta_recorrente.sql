-- Migration V20: contas fixas (recorrentes). Um job diário gera a conta a pagar de cada
-- competência (mês) com 10 dias de antecedência do vencimento.

CREATE TABLE conta_recorrente (
  id               BIGSERIAL PRIMARY KEY,
  empresa_id       BIGINT NOT NULL REFERENCES empresa(id),
  usuario_id       BIGINT NOT NULL REFERENCES usuario(id),
  categoria_id     BIGINT NOT NULL REFERENCES categoria(id),
  descricao        VARCHAR(200) NOT NULL,
  valor            NUMERIC(14,2) NOT NULL CHECK (valor > 0),
  -- 1..31; em mês mais curto, o vencimento cai no último dia do mês.
  dia_vencimento   INT NOT NULL CHECK (dia_vencimento BETWEEN 1 AND 31),
  ativo            BOOLEAN NOT NULL DEFAULT true,
  -- Competência (1º dia do mês) da próxima conta a gerar.
  proxima_geracao  DATE NOT NULL,
  versao           INT NOT NULL DEFAULT 0,
  criado_em        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_conta_recorrente_empresa_usuario ON conta_recorrente (empresa_id, usuario_id);
CREATE INDEX idx_conta_recorrente_geracao ON conta_recorrente (proxima_geracao) WHERE ativo;

-- Conta gerada por uma recorrente: de qual e de que competência. Excluir a recorrente não apaga
-- as contas já geradas (só desvincula).
ALTER TABLE conta_a_pagar
  ADD COLUMN recorrente_id BIGINT REFERENCES conta_recorrente(id) ON DELETE SET NULL,
  ADD COLUMN competencia DATE;

-- Idempotência do job: no máximo uma conta por recorrente e competência, garantida pelo banco
-- (INSERT ... ON CONFLICT DO NOTHING), mesmo com duas execuções ao mesmo tempo.
CREATE UNIQUE INDEX uk_conta_a_pagar_recorrente_competencia
  ON conta_a_pagar (recorrente_id, competencia)
  WHERE recorrente_id IS NOT NULL;
