# Handoff para o opencode: continuar a auditoria e as correções

> Escrito por Claude Code em 2026-12-01. Lê este arquivo inteiro antes de mexer em qualquer coisa.
> Tudo aqui é para ser feito em **pt-BR** (código, comentários, commits, PRs).

---

## 1. Prompt para colar no opencode

```
Você vai continuar o trabalho de auditoria e correção do repositório controle-gastos
(Spring Boot 4.1 + Spring AI 2.0 + Java 21 em api/, Next.js 16 BFF + UI em web/).
Leia HANDOFF-OPENCODE.md e AGENTS.md por inteiro antes de começar.

Regras obrigatórias:
- Um PR por lote (seção 4), branch própria a partir da main atualizada, commits pequenos.
- RED→GREEN: escreva/ajuste o teste que falha antes de corrigir.
- Gates antes de abrir PR: `cd api; .\mvnw.cmd -B clean verify` (unitários + ITs com
  Testcontainers), `cd web; npm run lint` e `npx tsc --noEmit`. Todos verdes.
- Revisão: depois dos gates, releia o diff inteiro como revisor de segurança/qualidade
  (seção 6) e corrija o que achar antes do PR.
- Encoding: siga AGENTS.md (UTF-8 sem BOM, LF). NUNCA escreva arquivo com PowerShell
  (Set-Content/Out-File/>). Use só a ferramenta de edição.
- NÃO altere migrations existentes (V1..V22). Schema novo = próxima versão livre.
- NÃO leia nem altere arquivos .env.
- Datas de negócio SEMPRE em America/Sao_Paulo via `common/Relogio` (injetável).
- Dinheiro: BigDecimal escala 2 HALF_EVEN na API; centavos (bigint) na web.
- Isolamento: toda consulta financeira filtra empresa_id E usuario_id do token (nunca do
  corpo/path). Consulta sem tenant só com @ConsultaDeJobSemTenant + ArchUnit.
- NUNCA use empresaId/usuarioId como tag do Micrometer. Sem dados pessoais em log.
- Contrato JSON da API: só adições retrocompatíveis.
- Se um teste existente falhar por mudança de comportamento que NÃO foi pedida, pare e
  explique no PR em vez de "consertar" o teste.

Comece pela seção 3 (o que está em andamento) e depois siga a seção 4 na ordem.
```

---

## 2. Estado atual (2026-12-01)

### Já na `main`
WA-1 (WhatsApp), CP-1..CP-5 (contas a pagar: baixa, conta manual, fatura inteira, contas fixas, IA, lembrete no WhatsApp com vencidas), cabeçalho da tela Contas a Pagar.

### PRs abertos (aguardando merge do dono)
| PR | Branch | O quê |
|---|---|---|
| #49 | `fix/ia-fontes` | Fontes da IA fora do texto, recolhidas em "Fontes (n)" no chat; sem fontes no WhatsApp; corrige teste intermitente `VerificadorPoliticaIaTest` (join na thread) |
| #50 | `fase/a-auth` | PR A: fecha pré-sequestro de conta (cadastro/convite com senha desligados por padrão via `AUTH_REGISTRO_COM_SENHA`), freio de força bruta por e-mail (5/15 min, reserva atômica), tempo constante, e-mail sem caixa (V22 índice `lower(email)`), logout revoga token, senha mínima 8 |
| #51 | `fase/b-sessao-web` | PR B: link de convite funciona sem sessão (proxy), falha da API não vira "sessão expirada" (`ApiIndisponivelError` + `app/error.tsx` com `retry()`), `?mes` inválido cai no mês atual, specs e2e com import estático |

> #49 e #50 trazem a MESMA correção do `VerificadorPoliticaIaTest` (commit idêntico): o merge do segundo não conflita.

---

## 3. Em andamento: PR C (`fase/c-importacao-limites`)

**Estado:** código pronto e testes unitários verdes. O `clean verify` completo foi disparado; se a branch ainda não tem PR aberto, rode os gates, revise e abra (título sugerido: "PR C: teto de custo da importação e limites do PDF").

**O que o PR C já faz:**
- `importacao/LimiteImportacaoService`: por usuário, 20 arquivos/hora e 60/dia (memória) + orçamento diário de custo de extração lido de `ai_uso_diario` (`AiUsoRepository.custoDoDia`, padrão US$ 0,50). Chamado no `ImportacaoController` ANTES de ler o PDF. `LimiteImportacaoExcedidoException` → 429.
- `ai/CascataEsgotadaException`: quando todos os modelos falham, a exceção leva o uso já cobrado; `IaExtracaoService.extrairUmChunk` soma esse uso (antes o caso mais caro nunca chegava ao `ai_uso_diario`).
- `PdfTextoExtractor`: guarda de bomba de descompressão (infla os streams Flate contando bytes, teto `importacao.max-memoria-bytes` = 64 MB), `setEndPage`, no máximo 2 PDFs lidos ao mesmo tempo (semáforo), RuntimeException do PDFBox vira IOException (o serviço marca ERRO só daquele arquivo).
- Dockerfile: usuário não-root, `-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError`.
- Testes: `LimiteImportacaoServiceTest`, bomba/lixo em `PdfTextoExtractorTest`, PDF quebrado em `ImportacaoServiceTest`, 429 por orçamento em `ImportacaoPdfIntegrationTest`.

**Pendências do PR C apontadas na revisão (fazer no mesmo PR ou num PR C2):**
1. **Orçamento checado só por requisição (M1).** Mover a reserva para dentro de `ImportacaoService.analisar` (depois da validação do lote, usar a constante `MAXIMO_ARQUIVOS` em vez do `<= 10` do controller) e checar o custo do dia ANTES de cada arquivo; acima do orçamento, os arquivos restantes viram ERRO "limite diário".
2. **Teto global (M2).** Somar o custo de extração do dia de TODOS os usuários (`SELECT SUM(custo_usd) FROM ai_uso_diario WHERE data=? AND operacao='extracao'`) e barrar acima de `importacao.limite.custo-diario-global-usd` (ex.: 5.00). Cadastro pelo Google é aberto: N contas = N orçamentos.
3. **Devolver cota de arquivo que não custou (L1).** `liberar(usuarioId, n)` para arquivos DUPLICADO, inválidos, SEM_TEXTO ou IA indisponível sem custo registrado.
4. **`Retry-After` no 429 (L4).**
5. Testes: 429 por contagem via HTTP (ProblemDetail), lote vazio/>10 não consome cota.

---

## 4. Backlog da auditoria (ordem por risco, um PR por item)

Fonte: auditoria de lancamento, importacao, dashboard, categoria, auth/usuario/empresa, helpdesk, config, common e web BFF. Todos os itens foram verificados no código.

### PR D: deduplicação da importação por usuário (migration nova)
- **I1.** Índices únicos são por empresa, mas as buscas são por usuário, e a V14 juntou vários usuários na mesma empresa:
  - `V3__importacoes_pdf.sql:19`: `UNIQUE(empresa_id, hash_sha256)`.
  - `V3:88`: `idx_lanc_dedupe(empresa_id, chave_dedupe)`.
  - Efeitos: usuário B importa o mesmo PDF que A e o lote inteiro dá 500; B confirma um lançamento cuja chave A já tem e recebe `LinhaInvalidaException` com o texto do SQL, sem conseguir confirmar.
  - Correção: migration nova com `UNIQUE (empresa_id, usuario_id, hash_sha256)` e `UNIQUE (empresa_id, usuario_id, chave_dedupe) WHERE chave_dedupe IS NOT NULL`, depois remover o constraint e o índice antigos.
  - Teste: dois usuários da mesma empresa.
- **I2.** `Deduplicador.java:37-48` monta a chave só com `tipo|data|valor|categoria`:
  - duas corridas de Uber de R$ 15 no mesmo dia viram uma, e a segunda some sem aviso;
  - `ImportacaoService` marca o item como `IMPORTADO` sem `lancamentoId`.
  - Correção: incluir descrição normalizada e contador de ocorrência no documento; status próprio `DUPLICADO`; duplicata vinda de OUTRO documento vira alerta para o usuário decidir.
- **Lógica morta.** `ImportacaoService.marcarDuplicadosExternos` monta chaves com `tipo`/`categoriaNome` crus da IA e elas nunca casam com as dos lançamentos. Corrigir junto.

### PR E: concorrência na confirmação da importação
- **I3.** `ImportacaoService.confirmar` (~398-490) não trava nada e `gravarContaAPagar` (~603-640) ignora `chaveDedupe`. Com duplo clique ou retry depois de 504 do BFF (timeout padrão de 5 s), o mesmo documento é confirmado em dobro, criando contas a pagar e faturas duplicadas.
- Correção:
  - `@Lock(PESSIMISTIC_WRITE) findByIdAndEmpresaIdAndUsuarioIdForUpdate` e retorno imediato se o status já for `CONFIRMADO`;
  - rota BFF `web/app/api/importacoes/[id]/confirmar/route.ts` com `IMPORTACAO_TIMEOUT_MS`;
  - migration com `UNIQUE` em `fatura_cartao(documento_id)` e coluna de dedupe em `conta_a_pagar`.
- Teste: dois confirms concorrentes.

### PR F: erros e logs
- **I4.** Detalhes internos vazam e dados pessoais chegam ao log:
  - `LancamentoService.java:266-268` e `ImportacaoService.java:480-482` embrulham `getMessage()` de qualquer `RuntimeException` (inclusive "duplicate key ... Key (...)=(...)" do Postgres) e devolvem ao cliente;
  - `ProblemDetailExceptionHandler` (~308) devolve a mensagem de qualquer `IllegalArgumentException`;
  - não há handler de `DataIntegrityViolationException`, que cai no genérico com `LOG.error` e stack, levando para o log o e-mail que está no `Key (email)=(...)`.
  - Correção: só exceção de domínio repassa mensagem; handler 409 para `DataIntegrityViolationException` que loga só o nome do constraint; trocar os `IllegalArgumentException` dos serviços por exceções de domínio.
- **I8.** `LancamentoService.java:236-249` faz `LocalDate.of(ano, mes, 1)` sem validar, e `mes=13` vira 500. Validar `ano`, `mes` e `size` como em `DashboardService.validarAnoMes`.
- **I5.** DTOs sem `@Size` dão 500 com log de ERRO:
  - `LancamentoRequest.descricao` e `LancamentoLinha` (coluna `VARCHAR(200)`);
  - `ConviteRequest.email` (160);
  - nome do arquivo importado (`VARCHAR(255)`, truncar);
  - `LancamentoLoteRequest.linhas` (`@Size(max=500)`).
- **CPF.** `SanitizadorTexto` só mascara CPF/CNPJ formatado. CPF cru com 11 dígitos vai para a IA e para os logs (via `LogRedacao`, por exemplo no nome do arquivo).
- **Mojibake.** `importacao/model/ImportacaoDocumento.java:21` tem "â€”".

### PR G: datas de São Paulo na web
- **I7.** Datas de negócio calculadas em UTC na web:
  - `components/LancamentoFormDialog.tsx:93,123` e `LoteSheet.tsx:83,157` usam `new Date().toISOString()`, então depois das 21h o padrão já é amanhã;
  - `app/page.tsx` e `app/lancamentos/page.tsx` pegam o mês padrão em UTC (o PR B só validou o `?mes`).
  - Correção: helper `hojeSP()` / `mesAtualSP()` com `Intl.DateTimeFormat("en-CA", { timeZone: "America/Sao_Paulo" })` em `web/lib`, usado em todos esses lugares, mais teste.

### PR H: Origin e CSP no BFF
- **I13.** O BFF não confere a origem:
  - `web/lib/bff.ts` e as rotas de login/logout não checam `Origin`/`Sec-Fetch-Site`; o cookie é SameSite=Lax, então é defesa em profundidade;
  - os helpers server-side de `web/lib/api.ts` (~197, 313, 406, 429) não passam pela allow-list `urlApiSegura`;
  - as server actions (`app/lancamentos/actions.ts:24-33`) põem `id` na URL sem validar.
  - Correção: helper `exigirMesmaOrigem(request)` em toda rota BFF que altera dados, mais `Number.isSafeInteger(id)`.
- **I14.** Não há Content-Security-Policy em `web/next.config.ts`. Adicionar CSP (`default-src 'self'`, `connect-src 'self'`, nonce para scripts se precisar).
- Cookie com prefixo `__Host-` (`lib/session.ts`).
- Remover a rota morta `web/app/api/ai/rag/ingestir/route.ts`: a API exige `PLATFORM_ADMIN` e o JWT de usuário sempre leva 403.
- (Do PR A) Autenticar o BFF na API com segredo compartilhado e repassar o IP real do cliente num header. Com isso a API pode limitar por IP (hoje só vê o IP do proxy).

### PR I: desempenho e limpeza
- Paginação sem desempate: `LancamentoRepository.java:408` ordena só por `l.data desc`; acrescentar `l.id desc`.
- Consultas N+1:
  - `categoria` lazy no `LancamentoResponse` ao listar: usar `join fetch` ou `@EntityGraph`;
  - o lote busca usuário e categoria por linha (`LancamentoService:263-296`);
  - a confirmação busca a categoria por item (`ImportacaoService:533-539`);
  - `findChavesDedupeByEmpresaIdAndUsuarioId` carrega todas as chaves; usar `IN (:chaves)`.
- `LancamentoService.categoria()` não checa `isAtivo()`, então ainda dá para lançar em categoria desativada.
- `CategoriaService.editar` (~153) não checa duplicata: nome repetido dá 500, e o `existsBy` diferencia maiúsculas.
- Remover os métodos mortos `LancamentoRepository.findByEmpresaIdAndUsuarioIdAndCategoriaId` e `...AndDataBetween`.
- Dinheiro como float na web:
  - `web/lib/chat.ts:70` (`Number(centavos)/100`): usar `formatarValorApi`;
  - `ContaAPagarForm.tsx:27` usa `toFixed`, mas só para exibir.
- Os helpers de escrita em `web/lib/api.ts` devolvem `null` e engolem a mensagem do ProblemDetail da API.
- O dashboard faz 6 chamadas à API por tela (`app/page.tsx`): criar endpoint de série de 6 meses.
- `getLancamentos`, `getCategorias`, `getImportacoes` e os outros ainda devolvem lista vazia numa falha da API. Aplicar o padrão do PR B (`ApiIndisponivelError`).
- `getMe` roda duas vezes por render (layout + página): envolver em React `cache()`.
- Helpdesk:
  - `/api/helpdesk/**` exige `hasRole("USER")` sem `RoleHierarchy`, então ADMIN não consegue abrir chamado;
  - ainda dá para responder chamado `FECHADO`.
- Usuários:
  - `UsuarioService.atualizar` incrementa `token_version` mesmo quando só o nome muda, e o usuário cai;
  - `ultimoAdminAtivo` não trava nada (dois admins rebaixando um ao outro deixam zero admins).
- JWT sem `iss`/`aud` (`JwtService`). `GoogleTokenValidator` aceita só o issuer `https://accounts.google.com`; aceitar também `accounts.google.com`.
- Serviços com construtor só de teste e colaborador nulo: `FerramentasIa`, `AiContextoService`, `WhatsappConfirmacaoService`. Atualizar os testes para passar mocks e remover os construtores extras.
- WhatsApp: o envio usa `SimpleClientHttpRequestFactory`; `WhatsappEnvioService.expirarConfirmacoes` é um TODO que não faz nada.
- A web não tem runner de testes unitários; hoje são specs do Playwright que chamam funções direto. Avaliar o Vitest.

---

## 5. Decisões que dependem do dono do projeto (NÃO decida sozinho)
1. **⚠️ Banco de produção no Render:** o plano Free expira em **2026-12-05** (está no `render.yaml`). Precisa migrar para o plano pago ou fazer backup. Ação do dono no painel.
2. **Autocadastro sem ADMIN (I12):** `TenantOnboardingService` cria o usuário como `USER`.
   - Esse usuário não consegue gerenciar categorias nem os grupos 50/30/20.
   - Os chamados dele vão para uma fila de admin que ninguém vê.
   - Depois da V14, o ADMIN da semente vê nome, e-mail e chamados dos usuários que foram juntados na empresa dele (questão de LGPD).
   - Pergunte qual é o modelo pretendido antes de mudar.
3. **Admin da semente `admin@controle.com`:** é público (está no repositório) e o domínio não é do projeto.
   - O PR A impede que o Google assuma essa conta enquanto ela não estiver verificada.
   - Qualquer pessoa ainda consegue travar o login por senha dela por 15 minutos.
   - Recomendação: o dono troca o e-mail por um dele e marca como verificado.
4. **Valores do teto da importação** (20/h, 60/dia, US$ 0,50/dia): confirmar com o dono.
5. **Avaliação da IA** (`docs/avaliacao-ia.md`): precisa da chave da OpenRouter do dono. Cobre os 6 casos de contas e o comportamento das fontes.
6. **Template do lembrete no WhatsApp:** cadastrar na Meta com o texto de `docs/whatsapp-lembrete.md`.

---

## 6. Como trabalhar (o que funcionou aqui)

### Ciclo por PR
1. `git fetch origin && git checkout -b <branch> origin/main`.
2. Escreva o teste que falha e veja falhar.
3. Corrija.
4. Rode os testes da área (`.\mvnw.cmd -B test -Dtest=Classe1,Classe2`). Para IT: `.\mvnw.cmd -B verify -Dtest=NONE -Dit.test=ClasseIT -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`.
5. Gates completos (veja o prompt).
6. Revise o diff inteiro procurando:
   - BOLA e tenant;
   - corrida e transação;
   - fuso;
   - dinheiro;
   - dados pessoais em log;
   - mensagem interna vazando;
   - testes faltando;
   - código morto.
7. Corrija o que a revisão achar e rode os gates de novo.
8. Commits pequenos, em pt-BR, explicando o porquê.
9. `git push -u origin <branch>` e `gh pr create --base main` com uma descrição contendo: problema, correção, revisão, testes, gates e pendências.

### Armadilhas conhecidas
- **Docker Desktop** cai por falta de memória e os ITs falham com "Could not find a valid Docker environment". Reinicie com `Start-Process "C:\Program Files\Docker\Docker\Docker Desktop.exe"` e espere `docker info` responder. Nunca rode dois `verify` com Testcontainers ao mesmo tempo.
- Depois de interromper um `verify`, sobram processos Java do Maven, do surefire e do failsafe. Mate-os antes de rodar de novo.
- **`verify` sem `clean`** às vezes falha na descoberta de testes ("ClassSelector resolution failed") por classe velha em `target/`. Use `clean verify`.
- **Spotless:** rode `.\mvnw.cmd -q spotless:apply` antes do verify; o `spotless:check` faz parte do build.
- **Encoding:** `EncodingTest` falha com mojibake (`Ã§`, `?` no meio de palavra). Edite só com a ferramenta de edição.
- **Specs web (Playwright) que rodam sem servidor:**
  - `e2e/sessao-convite.spec.ts`, `google-oauth.spec.ts` e `auth-bff.spec.ts`;
  - rode com `npx playwright test e2e/<arquivo>`;
  - use import **estático** no topo; `await import()` dentro do teste dá `SyntaxError: Unexpected token 'export'`;
  - os demais specs precisam de API (:8080) e web (:3000) no ar.
- **Worktree novo da web:** rode `npm ci` e `npx next typegen` antes do `tsc`; sem os tipos gerados, falta `LayoutProps`.
- **Limitadores em memória:** `LimiteLoginService` e `LimiteImportacaoService` são compartilhados entre classes de IT que reaproveitam o mesmo contexto Spring. Uma classe que faz muitos logins ou uploads com o mesmo usuário precisa subir os limites em `@SpringBootTest(properties=...)` (exemplo: `ImportacaoPdfIntegrationTest`).
- **Cadastro e convite com senha** estão desligados por padrão (PR A). O IT que precisa deles liga `auth.registro-com-senha.habilitado=true` (exemplo: `AuthPublicoIntegrationTest`).
- **Next 16:**
  - `app/error.tsx` usa `retry()`; `reset()` não busca a página de novo;
  - em `catch` que envolve `cookies()` ou `redirect()`, chame `unstable_rethrow(e)`;
  - na dúvida, a documentação da versão instalada está em `web/node_modules/next/dist/docs/`.
- **IT novo:** o nome termina em `IntegrationTest` (o failsafe pega assim) e a classe sobe o próprio Postgres (`pgvector/pgvector:pg16`).

### Onde as coisas estão
- **Isolamento:** `api/src/test/.../common/ArchUnitIsolamentoTest.java` e `IsolamentoUsuarioRepositoryTest.java`. Consulta sem tenant exige `@ConsultaDeJobSemTenant`.
- **Erros → ProblemDetail:** `api/.../config/ProblemDetailExceptionHandler.java`.
- **Relógio:** `api/.../common/Relogio.java`, com `Relogio.fixo(Instant)` nos testes.
- **BFF:** `web/lib/bff.ts` (`encaminharParaApi`), com a allow-list em `web/lib/bff-helpers.ts` (`CAMINHOS_PERMITIDOS`).
- **Dinheiro na web:** `web/lib/money.ts` (`centavosDeString`, `normalizarValorParaApi`, `formatarValorApi`).
- **Documentação:**
  - `docs/avaliacao-ia.md`: avaliação da IA;
  - `docs/whatsapp-lembrete.md`: lembrete no WhatsApp;
  - `AGENTS.md`: regras do repositório.
