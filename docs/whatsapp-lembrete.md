# Lembrete de vencimento pelo WhatsApp

Todo dia às 09:00 (horário de São Paulo), a API manda um lembrete para quem ligou a opção. O lembrete só sai se houver contas a pagar não pagas em um destes casos:

- **já vencidas** há até `CONTAS_LEMBRETE_DIAS_VENCIDAS` dias (padrão 30);
- **vencendo** de hoje até hoje + `CONTAS_LEMBRETE_DIAS_ANTES` (padrão 3, contando os dois extremos).

O limite das vencidas existe para que uma conta esquecida, como uma paga fora do app e nunca baixada, não gere lembrete todo dia para sempre. Para lembrar de todas as vencidas, use um valor alto.

- **Opt-in por telefone, desligado por padrão.** O próprio usuário liga ou desliga em *Contas a Pagar → Lembrete no WhatsApp* (API `GET/PUT /api/whatsapp/lembrete`).
  - Para ligar, é preciso ter um número de WhatsApp vinculado e verificado.
  - Desligar sempre funciona.
  - Trocar de número não leva o opt-in junto.
- **No máximo 1 lembrete por usuário por dia.** A tabela `whatsapp_lembrete_enviado` controla isso e guarda só os últimos 30 dias.
  - Recusa certa da Meta (HTTP 4xx): a reserva do dia é apagada, e uma nova execução no mesmo dia tenta de novo. Isso só acontece quando a API sobe de novo.
  - Timeout, erro de rede ou 5xx: a reserva fica, porque a mensagem pode ter saído e reenviar duplicaria.
  - O processo cai entre a reserva e o envio: o usuário fica sem lembrete naquele dia.
- **Também roda quando a API sobe**, porque a instância pode hibernar e perder o cron. Nesse caso só envia entre 09:00 e 20:00. Fora dessa janela, o dia fica sem lembrete e o cron do dia seguinte segue normal.
- **Fatura do cartão conta como uma conta**, não uma por compra.
- **O lembrete não leva a descrição das contas**, só a quantidade, o total e a data limite. O detalhe fica no app.

## Template na Meta

Fora da janela de 24h da última mensagem do usuário, a Meta só entrega template aprovado. Crie no WhatsApp Manager um template da categoria **Utilidade**, idioma **Português (BR)**, com este corpo:

```
Você tem {{1}} conta(s) em aberto, somando {{2}}, entre vencidas e com vencimento até {{3}}. Abra o Controle de Gastos para ver os detalhes e dar baixa. Para não receber mais, desligue o lembrete em Contas a Pagar.
```

| Parâmetro | Conteúdo | Exemplo |
|---|---|---|
| `{{1}}` | quantidade de contas, vencidas e a vencer (fatura do cartão conta 1) | `3` |
| `{{2}}` | total, já formatado | `R$ 1.780,40` |
| `{{3}}` | data limite da janela (inclusive) | `13/03/2031` |

Os parâmetros são enviados nesta ordem: 1, 2, 3. Se mudar o texto, mantenha os três.

## Variáveis de ambiente

| Variável | Padrão | Para quê |
|---|---|---|
| `WHATSAPP_TEMPLATE_LEMBRETE` | vazio | Nome do template aprovado. **Vazio = nenhum lembrete é enviado**: a API só registra um log INFO. |
| `CONTAS_LEMBRETE_CRON` | `0 0 9 * * *` | Horário do job, no fuso America/Sao_Paulo. |
| `CONTAS_LEMBRETE_NA_INICIALIZACAO` | `true` | Rodar também ao subir, só entre 09:00 e 20:00. |
| `CONTAS_LEMBRETE_DIAS_ANTES` | `3` | Contas a vencer: de hoje até hoje + N dias. |
| `CONTAS_LEMBRETE_DIAS_VENCIDAS` | `30` | Contas vencidas: só as que venceram há até N dias. |

O envio também exige `WHATSAPP_ACCESS_TOKEN` e `WHATSAPP_PHONE_NUMBER_ID`. Sem eles nada é enviado.
