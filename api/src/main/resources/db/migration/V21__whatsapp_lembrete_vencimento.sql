-- CP-5: lembrete de vencimento de contas a pagar pelo WhatsApp.
--
-- Opt-in por telefone, desligado por padrão: só recebe quem pediu (consentimento do canal, LGPD).
ALTER TABLE usuario_telefone
  ADD COLUMN lembrete_vencimento BOOLEAN NOT NULL DEFAULT false;

COMMENT ON COLUMN usuario_telefone.lembrete_vencimento IS
  'Opt-in do lembrete diário de contas a vencer (template WHATSAPP_TEMPLATE_LEMBRETE)';

-- No máximo 1 lembrete por usuário por dia (dia em America/Sao_Paulo). A chave primária é o
-- controle: o job reserva com INSERT ... ON CONFLICT DO NOTHING antes de enviar e apaga a reserva se
-- a Meta recusar, para tentar de novo na próxima execução.
CREATE TABLE whatsapp_lembrete_enviado (
  usuario_id  BIGINT      NOT NULL REFERENCES usuario(id) ON DELETE CASCADE,
  dia         DATE        NOT NULL,
  empresa_id  BIGINT      NOT NULL REFERENCES empresa(id) ON DELETE CASCADE,
  enviado_em  TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (usuario_id, dia)
);

CREATE INDEX idx_whatsapp_lembrete_empresa ON whatsapp_lembrete_enviado (empresa_id);
