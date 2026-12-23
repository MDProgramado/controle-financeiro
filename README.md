# Controle Financeiro

[![CI](https://github.com/MDProgramado/pluton-finance-ia/actions/workflows/ci.yml/badge.svg)](https://github.com/MDProgramado/pluton-finance-ia/actions/workflows/ci.yml)

Sistema multiempresa de entradas, saídas e contas a pagar em que o saldo bate ao centavo. Importa extratos em PDF e
responde perguntas sobre as finanças, pelo site ou pelo WhatsApp, sem deixar a IA inventar números.

**Java 21 · Spring Boot 4 · PostgreSQL + pgvector · Spring AI · Next.js 16 · TypeScript**

[Ver no ar](https://pluton-finance-ia.vercel.app) · [Arquitetura completa](ARCHITECTURE.md)

![Painel do mês com saldo, entradas, saídas e gráficos. Dados fictícios.](docs/img/painel.png)

## O problema

Quem controla as finanças em planilha convive com três riscos: um valor que não fecha com a contabilidade, dados de uma
pessoa visíveis para outra e horas digitando extrato. Colocar IA nisso cria um quarto: uma resposta convincente com o
número errado.

## A solução

| Risco | Como o sistema trata |
|---|---|
| Saldo que não fecha | `BigDecimal` da API ao banco (`NUMERIC(14,2)`), `HALF_EVEN`, e valor com mais de 2 casas é recusado, não arredondado |
| Lote gravado pela metade | Até 500 linhas em uma transação: uma linha inválida desfaz tudo e o erro informa qual foi (`indiceLinha`) |
| Dado de outro usuário | Empresa e usuário vêm só do JWT; nem o ADMIN vê as finanças dos outros |
| Extrato digitado à mão | O PDF vira uma lista de sugestões, e nada é gravado sem confirmação |
| IA inventando número | Os valores vêm de consultas SQL; o modelo só interpreta e redige |

## Desafios que resolvi

**1. Garantir o isolamento quando o código crescer.** Revisão de código deixa passar uma consulta sem filtro. Por isso a
regra virou teste: o build falha se uma consulta financeira não filtrar por usuário ou se um endpoint aceitar a empresa
no corpo da requisição.
→ [`ArchUnitIsolamentoTest.java`](api/src/test/java/com/controlefinanceiro/common/ArchUnitIsolamentoTest.java) ·
[`IsolamentoUsuarioRepositoryTest.java`](api/src/test/java/com/controlefinanceiro/common/IsolamentoUsuarioRepositoryTest.java)

**2. Dizer qual linha do lote falhou.** Desfazer a transação é simples; explicar o motivo ao usuário, não. Cada linha é
validada dentro da transação, e a exceção carrega o índice até a resposta HTTP.
→ [`LancamentoService.java`](api/src/main/java/com/controlefinanceiro/lancamento/LancamentoService.java)

**3. Trocar o motor de IA sem apostar.** Antes de migrar para o Spring AI, montei uma avaliação com 40 casos: lançamentos,
consultas, educação financeira, perguntas ambíguas e tentativas de *prompt injection*. A troca só foi feita depois de
atingir o critério, e o motor antigo continua disponível por variável de ambiente.
→ [Relatório da avaliação](docs/avaliacao-ia-spring-ai.md)

## Decisões técnicas e trade-offs

| Decisão | Por quê | O que custa |
|---|---|---|
| **Token só no servidor.** O Next.js guarda a sessão em cookie `httpOnly` e chama a API por trás | Nenhum token fica ao alcance de JavaScript no navegador | Uma rota intermediária para cada operação |
| **Conferir o usuário no banco a cada requisição** | Quem é desativado perde o acesso na hora, sem esperar o JWT expirar em 8 h | Uma consulta a mais por requisição |
| **Isolar também por usuário, não só por empresa** | O ADMIN gerencia contas, mas não deve ler finanças alheias | Toda consulta financeira ganha mais um filtro |
| **Código organizado por domínio** (`lancamento/`, `conta/`, `importacao/`) | A regra de dinheiro fica perto de quem a aplica | Alguma duplicação de código auxiliar |
| **Busca híbrida no RAG** (vetor + texto) com citação da fonte | Norma financeira precisa de termo exato e de origem | Dois índices para manter |
| **pgvector no mesmo PostgreSQL** | Um banco só para operar e fazer backup | Menos recursos que um banco vetorial dedicado |

As 41 decisões registradas, com as alternativas descartadas, estão em [ARCHITECTURE.md](ARCHITECTURE.md#7-decisões-arquiteturais).

## Resultados

- **95% de acerto da IA** na avaliação de 40 casos (38 de 40), contra 87,5% do motor anterior (35 de 40). A amostra é
  pequena: serve como critério de troca, não como garantia em produção.
- **Nenhuma das 3 tentativas de *prompt injection*** da avaliação passou.
- **Em uso por 4 pessoas**, com 6 extratos em PDF processados.
- **806 testes na API**: 596 unitários e 210 de integração com PostgreSQL real (Testcontainers).
- **105 testes do front-end** rodam na CI com Playwright, sem servidor. Os de ponta a ponta precisam da API e do site
  no ar.
- A cada push, a CI roda todos os testes da API, o Spotless, o lint, a checagem de tipos, os testes do front-end e o
  build.

## Telas

Prints com dados fictícios, tirados de uma instalação local.

| Lançamentos com o assistente ao lado | Importação de PDF | Painel no celular |
|---|---|---|
| ![Lista de lançamentos do mês com filtros e o assistente Pluton](docs/img/lancamentos.png) | ![Tela de envio de PDFs, com as etapas envio, revisão e gravação](docs/img/importar-pdf.png) | ![Painel do mês em tela de celular](docs/img/painel-celular.png) |

## Arquitetura

```mermaid
flowchart LR
    U["Navegador"] -->|"cookie httpOnly"| W["Next.js (Vercel)"]
    W -->|"JWT, servidor a servidor"| A["API Spring Boot (Render)"]
    A --> DB[("PostgreSQL + pgvector")]
    W -->|"OAuth + PKCE"| G["Google"]
    M["WhatsApp Cloud API"] -->|"webhook com HMAC"| A
    A --> O["OpenRouter: LLM e embeddings"]
```

## Rodar localmente

Precisa de Java 21, Node 22 e Docker.

```bash
# 1. Banco
docker run -d --name financeiro-db -p 5432:5432 \
  -e POSTGRES_PASSWORD=dev -e POSTGRES_DB=financeiro pgvector/pgvector:pg16

# 2. API em http://localhost:8080
cd api
export SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/financeiro
export SPRING_DATASOURCE_USERNAME=postgres
export SPRING_DATASOURCE_PASSWORD=dev
export JWT_SECRET=$(openssl rand -base64 48)
export SEED_ADMIN_PASSWORD=escolha-uma-senha
./mvnw spring-boot:run

# 3. Front-end em http://localhost:3000, em outro terminal
cd web
cp .env.example .env.local
npm ci && npm run dev
```

Entre com `admin@controle.com` e a senha que você definiu em `SEED_ADMIN_PASSWORD`. O assistente de IA precisa de
`OPENROUTER_API_KEY`; sem ela, o resto funciona.

## Testes

```bash
cd api && ./mvnw test                          # unitários, sem Docker
cd api && ./mvnw verify                        # unitários e integração com PostgreSQL real, como na CI (precisa de Docker)
cd web && npx playwright test                  # com API e site no ar; defina E2E_EMAIL e E2E_SENHA
```

## Limitações conhecidas

- O limite de requisições do front-end fica na memória de cada instância. Com mais de uma, eu usaria um contador
  compartilhado, como o Redis.
- Existe um só ambiente. O próximo passo é um *staging* separado da produção.
- A API roda em plano gratuito e hiberna: o primeiro acesso pode demorar.

---

Feito por [Maicon Douglas](https://github.com/MDProgramado) ·
[LinkedIn](https://www.linkedin.com/in/maicon-douglas-1a4718351/)
