# Estratégia Git: Branches, Commits e Pull Requests — SmartApi (`docs/git-workflow.md`)

Este documento define o fluxo de versionamento da **SmartApi**, alinhado ao ecossistema (`Identix / Auth.Api`, `Fin-API` e `FinControl`) e otimizado para colaboração humana e **fluxo AI-First** (commits semânticos e atômicos, rastreabilidade de prompts/tools/contratos e Pull Requests padronizados).

---

## 1. Estratégia de Branches

O repositório utiliza uma **branch intermediária (`preview`)** para isolar e homologar alterações (novas `@Tool`s, ajustes de `system.st`, contratos OpenFeign com `Fin-API`/`Auth.Api` e fluxo do Bot Telegram) antes da promoção para `main`:

```mermaid
flowchart LR
    F["Branches de Trabalho (feat/*, fix/*, refactor/*, test/*, chore/*)"] -->|PR #1: Homologação| P["preview (Integração & Homologação)"]
    P -->|PR #2: Release| M["main (Estável / Produção - Render)"]
    H["hotfix/* ou docs/* (Exceções)"] -->|PR direto| M
    M -.->|Sync obrigatório pós-merge| P
```

### Estrutura e Regras
1. **`main` (Produção / Estável):**
   - Contém o código consolidado, compilável e estável (deploy via `Dockerfile` no Render).
   - **Nunca** realizar commits diretos de funcionalidades na `main`.
   - Recebe merges via Pull Request a partir da `preview` (ou exceções de `hotfix/*` e `docs/*`).
2. **`preview` (Branch Intermediária de Homologação):**
   - Concentra entregas parciais para validação integrada com `Fin-API`, `Identix / Auth.Api`, Redis, Telegram e Google Gemini.
   - **Importante:** Sempre manter sincronizada com a `main` após releases ou hotfixes para evitar divergência de contratos entre branches.
3. **Branches de Trabalho (`<tipo>/<descricao-kebab-case>`):**
   - Devem ser curtas, focadas em um único escopo e criadas a partir da `preview` atualizada:
     - `feat/` — Nova `@Tool`, fluxo no Telegram, integração com endpoint da `Fin-API` ou endpoint REST (ex.: `feat/wallet-and-card-resolution-tools`)
     - `fix/` — Correção de bug (ex.: `fix/chat-id-propagation-list-categories`)
     - `refactor/` — Melhoria interna de arquitetura/código sem quebrar contrato (ex.: `refactor/decouple-domain-from-infra`)
     - `test/` — Criação ou ampliação de testes unitários ou de integração (`*IT.java`) (ex.: `test/transaction-service-unit-tests`)
     - `docs/` — Documentação técnica e guia AI-First (ex.: `docs/ai-first-context-and-flows`)
     - `chore/` — Atualização de `pom.xml`, `Dockerfile`, `entrypoint.sh`, `compose.yml`, CI (ex.: `chore/align-spring-boot-versions`)
     - `hotfix/` — Correção crítica urgente em produção

### Ciclo de Vida Recomendado
1. Atualizar a branch base:
   ```powershell
   git checkout preview
   git pull
   ```
2. Criar a branch de trabalho:
   ```powershell
   git checkout -b feat/nome-da-entrega
   ```
3. Desenvolver, validar compilação (`.\mvnw.cmd clean compile`) e executar testes (`.\mvnw.cmd test` para unitários).
4. Abrir **PR da branch de trabalho → `preview`**.
5. Após validação integrada (Telegram Bot / Swagger / `Fin-API` / `Auth.Api`), abrir **PR de consolidação `preview` → `main`**.
6. Sincronizar `main` com `preview` (caso tenha havido hotfix) e remover a branch de trabalho mergeada.

---

## 2. Convenção de Mensagens de Commit e Commits Atômicos

Adotamos **Conventional Commits** em português, no modo imperativo ou gerúndio consistente, sem ponto final no título, combinados com a prática obrigatória de **commits atômicos**:

### Regra de Commits Atômicos
- **Uma responsabilidade coesa por commit:** cada commit deve representar uma única mudança lógica completa (ex.: separar um `fix` de `ThreadLocal`, uma migração de contrato Feign, uma atualização de `system.st` ou de `docs` em commits distintos quando não forem estritamente acoplados).
- **Estado sempre compilável e testável:** nenhum commit intermediário deve deixar o projeto quebrando `.\mvnw.cmd clean compile` ou testes unitários.
- **Facilidade de revisão e reversão:** commits pequenos e focados simplificam o code review (humano e por agentes de IA), tornam o `git bisect` confiável e permitem reverter uma alteração isolada (`git revert`) sem desfazer trabalho não relacionado.

```text
<tipo>(<escopo>): <descrição curta e objetiva>

[corpo opcional: explica o PORQUÊ da alteração, impactos em system.st, @Tool ou contratos com fin-api/auth]

[rodapé opcional: Breaking changes, Refs #issue]
```

> **Evolução do padrão:** O histórico anterior utilizava prefixos com barra (`feat/ ...`, `fix/ ...`, `refactor/ ...`, `code/ ...`). Padronizar novas entregas com `<tipo>(<escopo>): <descrição>` alinha este repositório ao restante do ecossistema (`fin-api`, `auth`, `fin`).

### Tipos Permitidos
| Tipo | Uso |
| :--- | :--- |
| `feat` | Nova `@Tool`, comando/fluxo no Telegram, endpoint REST ou integração |
| `fix` | Correção de bug (`ThreadLocal`, Redis TTL, contrato Feign, refresh token) |
| `hotfix` | Correção urgente diretamente para produção |
| `refactor` | Reestruturação interna sem alterar comportamento externo |
| `test` | Adição ou manutenção de testes em `src/test/java` |
| `docs` | Atualização de `CONTEXT.md` (raiz/camadas), `README.md` ou `docs/*` |
| `perf` | Otimização de prompts/tokens, cache Redis ou chamadas HTTP |
| `chore` | `pom.xml`, `Dockerfile`, `entrypoint.sh`, `compose.yml`, CI |

### Escopos Sugeridos
`telegram`, `ai`, `prompt`, `tools`, `auth`, `feign`, `redis`, `audio`, `api`, `security`, `docker`, `docs`, `tests`

### Exemplos
```text
fix(tools): utiliza chatId do TelegramContext em listCategories em vez de 1L fixo
fix(auth): verifica refreshToken no Redis em hasVinculedUser e rotaciona refresh token
feat(feign): migra IFinanceClient para POST /api/transactions com Idempotency-Key
refactor(prompt): atualiza system.st para contratos canonicos da fin-api Fase 5
test(services): adiciona testes unitarios para TransactionService e AuthService
docs(context): atualiza CONTEXT.md modular, flows.md e diagnostico Fase 5
```

---

## 3. Padrão de Pull Requests (PR) e Critérios de Merge

- **Título da PR de Trabalho (`<tipo>/*` → `preview`):** segue o formato do commit principal (ex.: `feat(feign): migra criacao de transacoes para contratos em ingles`).
- **Título da PR de Release (`preview` → `main`):** `release: consolida entregas para main (<resumo>)`.
- **Descrição:** utilize sempre o template oficial em [`.github/pull_request_template.md`](../.github/pull_request_template.md).

### Critérios Obrigatórios para Merge
1. Build Maven verde (`.\mvnw.cmd clean compile`) e testes unitários aprovados sem regressões.
2. Nenhum segredo, token de bot (`TELEGRAM_BOT_TOKEN`), chave de API (`GENAI_KEY`) ou senha hardcoded no diff.
3. Contratos HTTP com `Fin-API` e `Identix / Auth.Api` verificados (incluindo envio de `Idempotency-Key` em mutações e ausência de novas chamadas a rotas legadas PT-BR).
4. Limpeza de `ThreadLocal` (`TelegramContext.clear()` e `ToolResultHolder.clear()`) garantida em blocos `finally` nos pontos de entrada alterados.
5. Documentação AI-First (`CONTEXT.md` raiz/camadas e `docs/flows.md`) atualizada no mesmo PR quando aplicável.
