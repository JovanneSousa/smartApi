# CONTEXT.md — SmartApi (Java 25 + Spring Boot 4 + Spring AI)

> **Propósito:** Hub e índice roteador **AI-First** da **SmartApi**. Leia este arquivo primeiro e, em seguida, abra **apenas o `CONTEXT.md` da camada relevante** para sua tarefa, evitando a leitura integral do repositório.

---

## 1. Visão Geral do Projeto

A **SmartApi** é o assistente financeiro inteligente do ecossistema, construído em **Java 25**, **Spring Boot 4.0.6** (com starters explícitos em `4.1.0`), **Spring AI 2.0.0-M8** (Google Gemini / GenAI), **OpenFeign 5.0.2**, **Redis** (`StringRedisTemplate`) e **Telegram Bots Long Polling 10.0.0**. Permite que usuários registrem transações financeiras via **texto ou voz** pelo **Bot do Telegram** ou pela **API REST** (`POST /transactions/ai`).

### Integrações no Ecossistema
- **`Identix / Auth.Api` (.NET 10):** Autenticação legada `v1` (`POST api/auth/login`) e renovação (`POST api/auth/refresh-token`) para o sistema `"fin"`, via OpenFeign (`IAuthClient`). *(Nota: endpoints `v1` marcados com `Deprecation: true` no IdP).*
- **`Fin-API` (.NET 10):** Consulta de categorias (`GET api/categories`) e criação de transações (`POST api/transacoes/novo` — rota legada da Fase 5), via OpenFeign (`IFinanceClient` + interceptor JWT).
- **Redis (`TokenStore`):** Cache de sessão por `chatId` (`token:<chatId>` TTL 15m; `refreshToken:<chatId>` TTL 8d).
- **Telegram Bots API (`telegrambots` 10.0.0):** Long Polling (`SmartApiBot`) e envio/download de mensagens e voz (`OkHttpTelegramClient` em `TelegramMessageHandler`).
- **Google Gemini (`spring-ai-starter-model-google-genai` 2.0.0-M8):** Transcrição nativa multimodal de áudio (`AudioTranscriber` com `temperature: 0.0`, sem `@Tool`s) e processamento de linguagem natural com **Tool Calling** (`@Tool`) via `ChatClient` usando `src/main/resources/prompts/system.st`.

---

## 2. Roteador de Leitura para Modelos de IA

Use a tabela abaixo para carregar apenas o contexto mínimo necessário:

| Se a tarefa envolve... | Leia primeiro | Complemento (se precisar) |
| :--- | :--- | :--- |
| Entidades, enums, exceções `ApiClientException`, contratos/interfaces | [src/main/java/com/jovanne/smartApi/domain/CONTEXT.md](src/main/java/com/jovanne/smartApi/domain/CONTEXT.md) | [docs/flows.md](docs/flows.md) |
| Serviços (`AuthService`, `TransactionService`, `AudioTranscriber`), `@Tool`, DTOs, `ToolResultHolder`, prompts | [src/main/java/com/jovanne/smartApi/application/CONTEXT.md](src/main/java/com/jovanne/smartApi/application/CONTEXT.md) | [src/main/java/com/jovanne/smartApi/domain/CONTEXT.md](src/main/java/com/jovanne/smartApi/domain/CONTEXT.md) |
| Controllers, OpenFeign (`IAuthClient`, `IFinanceClient`), configs, Redis (`TokenStore`), Telegram (`SmartApiBot`, `TelegramMessageHandler`) | [src/main/java/com/jovanne/smartApi/infraestructure/CONTEXT.md](src/main/java/com/jovanne/smartApi/infraestructure/CONTEXT.md) | [docs/flows.md](docs/flows.md) |
| Fluxos end-to-end (Telegram, REST, Spring AI, Auth, tabela de endpoints externos) | [docs/flows.md](docs/flows.md) | `CONTEXT.md` da camada |
| Migração para contratos em inglês (Fase 5) e novos recursos da `Fin-API` (Fases 0–4) | [docs/fin-api-phase5-migration-plan.md](docs/fin-api-phase5-migration-plan.md) | [docs/flows.md](docs/flows.md) |
| Estratégia de branches (`preview` → `main`), Conventional Commits e PRs | [docs/git-workflow.md](docs/git-workflow.md) | [.github/pull_request_template.md](.github/pull_request_template.md) |

### Direção de Dependências entre Camadas (Estado Real vs. Alvo)

> **Nota sobre grafia:** O pacote de infraestrutura no código se chama `infraestructure` (com `e`). Não renomear sem refactor coordenado.

```mermaid
flowchart LR
    Infra["infraestructure<br/>(Controllers, Telegram, Feign, Redis, Config)"] --> App["application<br/>(Services, @Tool, DTOs, ToolResultHolder)"]
    Infra --> Domain["domain<br/>(Entities, Enums, Interfaces, Exceptions)"]
    App --> Domain
    App -.->|"Acoplamento atual (Tech Debt)"| Infra
    Domain -.->|"Vazamento atual (Tech Debt)"| Infra
```

*(Evidências do vazamento atual: `domain/interfaces/ITransactionService.java:6` importa `TransactionResponse` de `infraestructure`; `domain/exceptions/apiExceptions/ApiClientException.java:3` importa `ApiErrorResponse` de `infraestructure`; `application/services/*` importam `TokenStore`, `IAuthClient`, `IFinanceClient`, `TelegramContext` e DTOs de `infraestructure`.)*

---

## 3. Invariantes Globais Obrigatórios

1. **Limpeza de `ThreadLocal` em `finally`:** `TelegramContext` (`CHAT_ID`) e `ToolResultHolder` (`RESULT`) são `ThreadLocal` em beans singleton. Todo ponto de entrada (`TelegramMessageHandler.handle`, `SmartApiBot.processUpdate`, `TransactionController.createTransaction`) **deve** limpar ambos em bloco `finally` (`clear()`) para evitar vazamento de sessão entre requisições/mensagens.
2. **Propagação de Sessão (`TelegramContext` → `FinanceClientConfig`):** Toda chamada ao `IFinanceClient` depende de `TelegramContext.getChatId()` estar preenchido na thread atual para que `FinanceClientConfig.financeInterceptor()` injete `Authorization: Bearer <jwt>` lido do Redis (`TokenStore`).
3. **Captura Estruturada de Tool Calling (`ToolResultHolder`):** Como `ChatClient.call().content()` retorna apenas `String`, toda `@Tool` que chama APIs externas deve gravar o `ToolResult` (`statusCode`, `success`, `message`, `errors`) em `ToolResultHolder` antes de retornar ao LLM.
4. **Retry Único em `401` (`TransactionService.executeWithRetry`):** OpenFeign opera com `Retryer.NEVER_RETRY` (`ApiClientConfig.java:16`). A renovação de token ocorre exclusivamente no `executeWithRetry` ao capturar `ApiUnauthorizedException` lançada pelo `ApiErroDecoder`.
5. **Contexto Dinâmico no System Prompt (`system.st`):** Nunca deixar o LLM adivinhar a data atual ou IDs de categorias. Sempre injetar `currentDateTime` (ISO DateTime) e `categories` (`CategoryDTO.formatSystemPrompt`) via `src/main/resources/prompts/system.st`.
6. **Segredos apenas via Variáveis de Ambiente:** Nunca versionar `GENAI_KEY`, `TELEGRAM_BOT_TOKEN`, URLs de produção ou senhas de Redis em código ou `application.yml`.

---

## 4. Anti-Patterns ("O que NÃO fazer")

- **Não fixar `chatId` hardcoded** (ex.: `var chatId = 1L;` em `TransactionService.java:80` — bug P0 conhecido que quebra multi-usuário e sobrescreve o `ThreadLocal`).
- **Não retornar `null` sem checagem ao ler `ToolResultHolder.get()`:** se o LLM responder diretamente ao usuário sem invocar nenhuma `@Tool`, `holder.get()` será `null` (causando `NullPointerException` como ocorre hoje em `TransactionController.java:69`).
- **Não logar tokens, senhas ou chaves de API** (ex.: `System.out.println(System.getenv("GENAI_KEY"))` em `SmartApiApplicationTests.java:19` ou `ex.printStackTrace()` / `System.out.println` em `GlobalExceptionHandler.java:32` e `TelegramMessageHandler.java:117,136-138` — usar SLF4J sem vazar segredos).
- **Não usar `Retryer` automático do Feign em `POST` sem `Idempotency-Key`:** risco de duplicação de lançamentos financeiros na `Fin-API`.
- **Não registrar `@Tool` sem implementação real** (ex.: `list-transactions-by-period` em `TransactionService.java:74-77` lança `UnsupportedOperationException`, quebrando a conversa quando o LLM a seleciona).
- **Não adicionar novas chamadas às rotas legadas em PT-BR da `Fin-API`** (`/api/transacoes/*`, `/api/usuarios`): usar os contratos canônicos em inglês descritos em [docs/fin-api-phase5-migration-plan.md](docs/fin-api-phase5-migration-plan.md).
- **Não criar novos acoplamentos de `domain` → `infraestructure`:** interfaces e exceções de domínio não devem depender de DTOs HTTP externos.

---

## 5. Pontos de Extensão

- **Nova `@Tool` para o LLM:**
  1. Adicione o contrato em `domain/interfaces/` e implemente o método anotado com `@Tool(name = "...", description = "...")` no serviço correspondente em `application/services/`.
  2. Registre o resultado estruturado em `ToolResultHolder` e use `executeWithRetry` nas chamadas ao `IFinanceClient`.
  3. Atualize `src/main/resources/prompts/system.st` com regras claras de uso e `docs/flows.md`.
- **Novo Endpoint na `Fin-API` ou `Auth.Api`:**
  1. Declare o método em `IFinanceClient` (ou `IAuthClient`) apontando para a rota canônica em inglês.
  2. Crie Request/Response records em `infraestructure/http/request/` e `infraestructure/http/response/external/`.
  3. Envie `Idempotency-Key` em operações de escrita (`POST`) e propague `X-Correlation-Id` quando disponível.
- **Novo Canal ou Comando no Telegram:**
  1. Estenda `TelegramMessageHandler.handle(Message)` preservando o bloco `try/finally` de limpeza do `TelegramContext` e `ToolResultHolder`.
- **Novo Teste Automatizado:**
  1. Prefira testes unitários rápidos com JUnit 5 + Mockito (sem depender de Redis/Gemini/OpenAI ativos).
  2. Mantenha testes de integração (`*IT.java`) isolados com `@EnabledIfEnvironmentVariable` apontando para a variável correta (`GENAI_KEY`, não `OPENAI_KEY`).

---

## 6. Variáveis de Ambiente e Configuração (`src/main/resources/application.yml`)

| Variável / Propriedade | Descrição | Onde é usada |
| :--- | :--- | :--- |
| `GENAI_KEY` | Chave de API do Google Gemini (`spring.ai.google.genai.api-key`) | `ChatClient` (Spring AI) |
| `GENAI_MODEL` | Modelo padrão do chat/tools (default: `gemini-2.5-flash`) | `application.yml` |
| `GENAI_TRANSCRIPTION_MODEL` | Modelo dedicado para transcrição multimodal (default: `gemini-2.5-flash`) | `AudioTranscriber` |
| `api.audio.max-size-bytes` | Limite máximo de tamanho de áudio em bytes (default: `10485760` = 10 MB) | `AudioMediaValidator` / `TelegramMessageHandler` |
| `FINANCE_URL` | Base URL da `Fin-API` (`api.financeira.url`) | `IFinanceClient` |
| `AUTH_URL` | Base URL da `Identix / Auth.Api` (`api.auth.url`) | `IAuthClient` |
| `TELEGRAM_BOT_TOKEN` | Token do Bot no BotFather (`telegram.bot.token`) | `TelegramConfig` e `TelegramMessageHandler` |
| `TELEGRAM_BOT_USERNAME` | Username do Bot (`telegram.bot.username`) | `application.yml` |
| `spring.data.redis.host` / `port` | Host (`localhost`) e porta (`6379`) do Redis (`password` comentado) | `TokenStore` |

---

## 7. Governança de Manutenção da Documentação

> **Regra Obrigatória em PRs:** Toda alteração que adicione, remova ou modifique controllers, `@Tool`s, prompts (`system.st`), clientes OpenFeign, DTOs de integração com `Fin-API`/`Auth.Api`, fluxo do Telegram, configuração de Redis ou suítes de teste **deve atualizar o `CONTEXT.md` da(s) camada(s) impactada(s) e `docs/flows.md`** no mesmo PR (ver checklist em [.github/pull_request_template.md](.github/pull_request_template.md)). Atualize este `CONTEXT.md` raiz se mudar a estrutura de camadas, integrações ou invariantes globais.

---

## 8. Comandos Úteis

```powershell
# Compilar o projeto (sem rodar testes *IT que exigem Redis/Gemini)
.\mvnw.cmd clean compile

# Executar testes (atenção: TokenStoreIT exige Redis local ativo na porta 6379)
.\mvnw.cmd test

# Gerar pacote JAR de produção
.\mvnw.cmd clean package -DskipTests

# Executar a aplicação localmente (requer Redis + GENAI_KEY, FINANCE_URL, AUTH_URL, TELEGRAM_BOT_TOKEN)
.\mvnw.cmd spring-boot:run

# Subir Redis via Docker Compose (atenção: compose.yml usa --requirepass minhaSenha)
docker compose up -d

# Build da imagem Docker (Redis embutido + Spring Boot via entrypoint.sh na porta 8080)
docker build -t smart-api .
```

Consulte **[docs/flows.md](docs/flows.md)** (fluxos ponta a ponta), **[docs/fin-api-phase5-migration-plan.md](docs/fin-api-phase5-migration-plan.md)** (plano de migração Fase 5) e **[docs/git-workflow.md](docs/git-workflow.md)** (branches `branch → preview → main`).
