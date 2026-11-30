-- Migration V18: user_id do contato da Meta (contacts[].user_id no webhook do WhatsApp).
-- Guardado quando vier, sem uso como chave por enquanto: a identificação do remetente continua
-- pelo número (wa_id / from).
ALTER TABLE usuario_telefone ADD COLUMN meta_user_id VARCHAR(128);
