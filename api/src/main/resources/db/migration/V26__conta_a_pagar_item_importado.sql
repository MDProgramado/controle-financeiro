-- PR E: uma conta a pagar por item importado. Confirmações simultâneas do mesmo documento (duplo
-- clique, nova tentativa depois de timeout) criavam contas em dobro; a trava no documento evita e
-- este índice garante no banco. A chave é o ITEM, não data+valor+descrição: a parcela 2/10 repete
-- os três da 1/10 e seria recusada.
ALTER TABLE conta_a_pagar
  ADD COLUMN importacao_item_id BIGINT REFERENCES importacao_item(id) ON DELETE SET NULL;

-- Contas já importadas: o item guarda a conta que gerou. Duplicatas antigas, sem item apontando
-- para elas, ficam com NULL (nenhum dado financeiro é apagado aqui).
UPDATE conta_a_pagar c
   SET importacao_item_id = i.id
  FROM importacao_item i
 WHERE i.conta_a_pagar_id = c.id
   AND i.empresa_id = c.empresa_id
   AND i.usuario_id = c.usuario_id;

CREATE UNIQUE INDEX uk_conta_a_pagar_item_importado
  ON conta_a_pagar (importacao_item_id)
  WHERE importacao_item_id IS NOT NULL;
