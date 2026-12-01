-- PR A: o login compara o e-mail sem diferença de maiúsculas (lower(email) = :email). Sem este
-- índice a busca vira varredura da tabela a cada login. Não é UNIQUE: contas antigas que diferem
-- só na caixa, se existirem, continuariam válidas (o login escolhe a digitada exatamente).
CREATE INDEX IF NOT EXISTS idx_usuario_email_lower ON usuario (lower(email));
