-- Migration V19: pagar a fatura de cartão inteira gera UM lançamento por categoria, e cada conta
-- da fatura aponta para o lançamento da sua categoria (N contas -> 1 lançamento). A chave única de
-- lancamento_id (V13) impedia isso: vira índice comum.
ALTER TABLE conta_a_pagar DROP CONSTRAINT uk_conta_a_pagar_lancamento;

CREATE INDEX idx_conta_a_pagar_lancamento ON conta_a_pagar (lancamento_id);

-- Origem MANUAL (conta criada na tela, sem importação). A coluna não tem CHECK: só documenta.
COMMENT ON COLUMN conta_a_pagar.origem IS 'CARTAO | EXTRATO | MANUAL';

-- Conta paga pela fatura inteira (não pela baixa individual): desfazer só ela é recusado e
-- desfazer a fatura só mexe nestas, preservando as baixas feitas uma a uma.
ALTER TABLE conta_a_pagar ADD COLUMN pago_via_fatura BOOLEAN NOT NULL DEFAULT false;
