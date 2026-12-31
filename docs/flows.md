# Mapeamento de Fluxos End-to-End — SmartApi (`docs/flows.md`)

Este documento mapeia todos os fluxos **reais** implementados hoje na **SmartApi**, com referências exatas de arquivos e linhas: entrada via Telegram (texto/voz) e REST, transcrição de áudio, orquestração de IA (Spring AI + Google Gemini + `@Tool`), autenticação com `Identix / Auth.Api`, propagação de tokens/headers e inventário completo de endpoints externos consumidos.

---

## 1. Visão Arquitetural Geral

```mermaid
flowchart LR
    TG["Usuário no Telegram<br/>(Texto / Voz)"] <-->|"Long Polling + Bot API"| Bot["SmartApiBot<br/>TelegramMessageHandler"]
    REST["Cliente HTTP<br/>(/transactions/*)"] <--> Ctrl["TransactionController"]
    Bot -->|"Voz (.ogg)"| TGFile["Telegram File API<br/>(GetFile + UrlResource)"]
    TGFile --> Py["AudioTranscriber<br/>(python + faster-whisper)"]
    Ctrl -->|"Áudio (MultipartFile)"| Py
    Bot --> AI["Spring AI ChatClient<br/>(Google Gemini GenAI)"]
    Ctrl --> AI
    AI -->|"@Tool register-transactions"| Svc["TransactionService"]
    Bot --> AuthSvc["AuthService"]
    Ctrl --> AuthSvc
    Svc -->|"401 -> refreshToken"| AuthSvc
    AuthSvc <--> Redis[(Redis: TokenStore<br/>token / refreshToken)]
    Svc <-->|"OpenFeign + FinanceClientConfig<br/>(Bearer JWT)"| Fin["Fin-API (.NET 10)"]
    AuthSvc <-->|"OpenFeign: IAuthClient"| Auth["Identix / Auth.Api (.NET 10)"]
    Fin -.->|"FinanceClientConfig lê JWT via TelegramContext"| Redis
```

---

## 2. Fluxo de Entrada via Bot do Telegram (Texto e Voz → Resposta Final)

**Evidência:** `SmartApiBot.java:25-36`, `TelegramMessageHandler.java:63-169`, `AudioTranscriber.java:32-72`.

```mermaid
sequenceDiagram
    participant U as Usuário (Telegram)
    participant Bot as SmartApiBot / TelegramMessageHandler
    participant Ctx as TelegramContext & ToolResultHolder
    participant Auth as AuthService / TokenStore (Redis)
    participant TG as Telegram Bot API
    participant Py as AudioTranscriber (Python)
    participant AI as ChatClient (Gemini)
    participant Svc as TransactionService (IFinanceClient)

    U->>Bot: Envia mensagem (Texto ou Voz)
    Bot->>Ctx: setChatId(chatId) e holderResult.clear()
    Bot->>Auth: hasVinculedUser(chatId) [tokenStore.hasToken(chatId)]

    alt Usuário sem access token ativo no Redis
        alt Texto contém "email:senha"
            Bot->>Auth: executeLogin(LoginDTO(chatId, email, senha, "fin"))
            Auth-->>Bot: Salva token (15m) e refreshToken (8d) no Redis
            Bot->>TG: SendMessage("Login realizado! Pode começar a usar.")
        else Saudação ou formato inválido
            Bot->>TG: SendMessage("Bem vindo! Envie seu login no formato: login:senha")
        end
    else Usuário autenticado
        Note over Bot,Auth: Bloco !tokenStore.hasToken(chatId) -> refreshToken(chatId)<br/>(TelegramMessageHandler.java:75-81) atualmente inalcançável<br/>porque hasVinculedUser() também checa apenas hasToken()
        opt Mensagem é áudio (message.hasVoice())
            Bot->>TG: GetFile(fileId) -> filePath
            Bot->>TG: GET https://api.telegram.org/file/bot<token>/<filePath>
            Bot->>Py: transcribe(UrlResource) -> copia .m4a temp -> python transcribe.py
            Py-->>Bot: Texto transcrito (stdout UTF-8)
        end
        Bot->>Svc: listCategories() [ATENÇÃO: hoje fixa chatId = 1L em TransactionService.java:80]
        Svc-->>Bot: Lista de CategoryDTO formatada ("id - name, ...")
        Bot->>AI: prompt().system(currentDateTime, categories).user(texto).call().content()
        AI->>Svc: Tool Call: register-transactions(TransactionAiDTO)
        Svc->>Svc: POST api/transacoes/novo (executeWithRetry em 401)
        Svc->>Ctx: holderResult.set(ToolResult)
        Svc-->>AI: ToolResult (ok/error)
        AI-->>Bot: Resposta textual final (result)
        alt toolResult != null && !toolResult.success()
            Bot->>TG: SendMessage("Erro <statusCode>: <result>")
        else Sucesso ou resposta direta sem tool
            Bot->>TG: SendMessage(<result>)
        end
    end

    Bot->>Ctx: finally: telegramContext.clear() e holderResult.clear()
```

---

## 3. Fluxo de Entrada via API REST (`TransactionController`)

**Evidência:** `TransactionController.java:56-95`.

### 3.1 `POST /transactions/login` (`TransactionController.java:80-95`)
1. Recebe `LoginDTO` (`chatId`, `email`, `password`, `system`).
2. Chama `authService.executeLogin(login)` → `IAuthClient.executeLogin` (`POST api/auth/login`).
3. Persiste `token:<chatId>` (15m) e `refreshToken:<chatId>` (8d) no Redis (`TokenStore`).
4. Lê o token recém-salvo (`tokenStore.getToken(login.chatId())`) e retorna `200 OK` com `InternalApiResponse`:
   ```json
   { "success": true, "data": { "token": "<jwt>" } }
   ```

### 3.2 `POST /transactions/ai` (`TransactionController.java:56-77`)
1. Recebe `multipart/form-data` com `file` (`MultipartFile`) e `chatId` (`@RequestParam Long`).
   - **Nota real do código:** o parâmetro `chatId` **não é atribuído** ao `TelegramContext`, e não há bloco `try/finally` limpando `TelegramContext` ou `ToolResultHolder`.
2. Chama `transactionService.listCategories()` (que fixa `chatId = 1L` no `TelegramContext`).
3. Transcreve `file.getResource()` via `AudioTranscriber.transcribe(...)`.
4. Chama `chatClient.prompt()` injetando `currentDateTime` e `categories` no template `classpath:/prompts/system.st`.
5. Lê `holder.get()` (sem checagem de nulidade na linha 69):
   - Se `!holder.get().success()`: retorna o `statusCode` do `ToolResult` com `ErrorResponse`.
   - Se `holder.get().success()`: retorna `201 Created` (`Location: /transactions`) com `InternalAiApiResponse` (`{ success, data, aiMessage }`).

---

## 4. Orquestração de IA (Spring AI, Prompts, `@Tool` e Resolução de Entidades)

**Evidência:** `ChatClientConfig.java`, `TransactionController.java:49-53`, `TelegramMessageHandler.java:57-60`, `src/main/resources/prompts/system.st`, `TransactionService.java:45-87`, `AuthService.java:28-33`.

```mermaid
flowchart TD
    In["Texto do Usuário<br/>(direto ou transcrito pelo faster-whisper)"] --> Cat["1. Resolução de Categorias<br/>TransactionService.listCategories()<br/>GET /api/categories"]
    Cat --> Prompt["2. Montagem do System Prompt (system.st)<br/>{currentDateTime} = ISO_DATE_TIME<br/>{categories} = 'id - name, ...'"]
    Prompt --> LLM["3. ChatClient -> Google Gemini<br/>(spring-ai-starter-model-google-genai 2.0.0-M8<br/>temperature: 0.8, defaultTools: TransactionService)"]
    LLM --> Decision{"Modelo decide chamar @Tool?"}
    Decision -- "Não (resposta direta)" --> TextOut["Retorna texto direto<br/>(holderResult.get() == null)"]
    Decision -- "register-transactions" --> Map["TransactionRequest.fromAi(TransactionAiDTO)<br/>type -> número (0=RENDA, 1=DESPESA)"]
    Map --> CallFin["IFinanceClient.createTransaction()<br/>POST api/transacoes/novo"]
    CallFin --> Holder["ToolResultHolder.set(ToolResult)"]
    Holder --> FinalLLM["LLM gera resposta amigável<br/>com base no ToolResult"]
    Decision -- "list-transactions-by-period" --> Err["Lança UnsupportedOperationException<br/>('Método não implementado')"]
```

### Estado Atual da Resolução de Entidades
| Entidade | Resolvida pela `SmartApi` hoje? | Como funciona hoje |
| :--- | :--- | :--- |
| **Categorias** | **Sim (via injeção no prompt)** | Busca `GET api/categories` na `Fin-API` antes de cada turno e injeta `"id - name"` em `{categories}` no `system.st`. |
| **Carteiras (`Wallets`)** | **Não** | `TransactionAiDTO` e `TransactionRequest` não possuem `walletId`; a `Fin-API` aplica a carteira padrão. O endpoint `/api/wallets/resolve` ainda não é consumido. |
| **Cartões de Crédito (`Cards`)** | **Não** | Sem suporte a `creditCardId` nem consumo de `/api/cards/resolve`. |
| **Parcelamentos / Recorrências** | **Legado** | O prompt (`system.st:20-41`) instrui `isRecurring`, `parcelas`, `parcelaAtual`, `recorrenciaType`, `recorrenciaEndDate` (embora os 2 últimos nem existam em `TransactionAiDTO`!). Ainda não usa `/api/installments` nem `/api/recurrences`. |

### Inventário de `@Tool`s Declaradas
| Nome da `@Tool` | Classe / Método | Registrada no `ChatClient`? | Status |
| :--- | :--- | :--- | :--- |
| `register-transactions` | `TransactionService.registerTransaction(TransactionAiDTO)` (`:46`) | Sim (`defaultTools(transactionService)`) | **Ativa** (chama rota legada `POST api/transacoes/novo`) |
| `list-transactions-by-period` | `TransactionService.listTransactionsByPeriod()` (`:74`) | Sim (`defaultTools(transactionService)`) | **Quebrada** — lança `UnsupportedOperationException` |
| `execute-login` | `AuthService.executeLogin(LoginDTO)` (`:28`) | Não (invocada apenas por código Java) | **Ativa** (anotação `@Tool` sem uso pelo LLM) |

---

## 5. Autenticação, Autorização e Propagação de Headers (`Identix / Auth.Api` ↔ `Fin-API`)

**Evidência:** `IAuthClient.java`, `IFinanceClient.java`, `AuthService.java`, `TokenStore.java`, `FinanceClientConfig.java`, `ApiClientConfig.java`, `ApiErroDecoder.java`, `TransactionService.java:89-100`.

```mermaid
flowchart TD
    A["Chamada ao IFinanceClient"] --> B["FinanceClientConfig.financeInterceptor()"]
    B --> C["chatId = TelegramContext.getChatId()"]
    C --> D["jwt = TokenStore.getToken(chatId) [Redis token:<chatId>]"]
    D --> E["Adiciona Header: Authorization: Bearer <jwt>"]
    E --> F["HTTP Request -> Fin-API<br/>(Retryer.NEVER_RETRY)"]
    F --> G{"HTTP Status"}
    G -- "200 OK" --> H["Deserializa ExternalApiResponse<T>"]
    G -- "401 Unauthorized" --> I["ApiErroDecoder -> ApiUnauthorizedException"]
    I --> J["TransactionService.executeWithRetry()"]
    J --> K["AuthService.refreshToken(chatId)<br/>Lê refreshToken:<chatId> no Redis<br/>POST api/auth/refresh-token { refreshToken, system: 'fin' }"]
    K --> L{"Refresh OK?"}
    L -- "Sim" --> M["Salva novo token:<chatId> no Redis<br/>Reexecuta action.get() (1 retry)"]
    L -- "Não (LOGIN_REQUIRED)" --> N["Propaga ApiUnauthorizedException -> ToolResult erro"]
    G -- "400 / 403 / 404 / 500" --> O["ApiErroDecoder -> Api*Exception tipada"]
```

### Status Real de Propagação de Headers para a `Fin-API`
| Header | Enviado hoje pela `SmartApi`? | Evidência / Observação |
| :--- | :--- | :--- |
| `Authorization: Bearer <jwt>` | **Sim** | Injetado por `FinanceClientConfig.java:24` quando `chatId != null` e `token != null`. |
| `Idempotency-Key` | **Não** | Ausente em `IFinanceClient.java` e `TransactionService.java`. Risco de duplicação em retries de criação de transação. |
| `X-Correlation-Id` | **Não** | Ausente em `FinanceClientConfig.java` e `ApiClientConfig.java`. Sem correlação ponta a ponta nos logs Loki da `Fin-API`. |

---

## 6. Tabela Completa de Endpoints Externos Consumidos pela `SmartApi`

| Serviço Externo | Método & Rota / Endpoint | Cliente / Arquivo & Linha | Auth / Headers | Request DTO | Response DTO | Status no Ecossistema |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **`Identix / Auth.Api`** | `POST ${api.auth.url}/api/auth/login` | `IAuthClient.java:19-20` (`AuthService.java:30`) | Anônimo (`Content-Type: application/json`) | `LoginRequest` (`chatId`, `email`, `password`, `system`) | `ExternalApiResponse<LoginResponse>` (`Token` + `UserToken`) | **Legado `v1` (`Deprecation: true`)** — IdP recomenda OAuth2/OIDC |
| **`Identix / Auth.Api`** | `POST ${api.auth.url}/api/auth/refresh-token` | `IAuthClient.java:22-23` (`AuthService.java:43`) | Anônimo (`Content-Type: application/json`) | `RefreshTokenRequest` (`UUID refreshToken`, `system: "fin"`) | `ExternalApiResponse<RefreshTokenResponse>` (`String token`) | **Legado `v1` (`Deprecation: true`)** + **incompatibilidade de DTO** (espera `String`, IdP retorna objeto `Token`) |
| **`Fin-API`** | `POST ${api.financeira.url}/api/transacoes/novo` | `IFinanceClient.java:27-29` (`TransactionService.java:54`) | `Authorization: Bearer <jwt>` *(sem `Idempotency-Key`)* | `TransactionRequest` (`id`, `type` num, `description`, `amount`, `categoryId`, `transactionDate`, `isRecurring`, `parcelas`, `parcelaAtual`) | `ExternalApiResponse<TransactionResponse>` (campos PT: `titulo`, `valor`, `categoriaId`, `dataMovimentacao`, ...) | **Deprecado (Fase 5)** → migrar para `POST /api/transactions` (e `/api/installments` / `/api/recurrences`) |
| **`Fin-API`** | `GET ${api.financeira.url}/api/transacoes/periodo` | `IFinanceClient.java:31-32` *(não chamado em runtime)* | `Authorization: Bearer <jwt>` | Nenhum *(faltam query params `startDate`/`endDate`)* | `List<TransactionResponse>` *(sem wrapper `ExternalApiResponse` — quebraria na deserialização)* | **Deprecado (Fase 5)** → migrar para `GET /api/transactions/period` |
| **`Fin-API`** | `GET ${api.financeira.url}/api/categories` | `IFinanceClient.java:34-35` (`TransactionService.java:82`) | `Authorization: Bearer <jwt>` | — | `ExternalApiResponse<List<CategoryDTO>>` (`id`, `name`) | **Canônico EN** (compatível; manter campos em inglês) |
| **Telegram Bots API** | Long Polling (`getUpdates`) | `TelegramConfig.java:25` (`SmartApiBot.java:10`) | Bot Token (`${telegram.bot.token}`) via SDK `telegrambots 10.0.0` | SDK `TelegramBotsLongPollingApplication` | `List<Update>` | Ativo |
| **Telegram Bots API** | `GetFile` + `GET https://api.telegram.org/file/bot<token>/<filePath>` | `TelegramMessageHandler.java:147-151` | Bot Token na URL (`OkHttpTelegramClient` + `UrlResource`) | `fileId` (voice) | Stream binário de áudio (`.ogg`) | Ativo *(atenção: token na URL pode vazar em stack traces)* |
| **Telegram Bots API** | `SendMessage` | `TelegramMessageHandler.java:162-165` | Bot Token via `OkHttpTelegramClient` | `SendMessage(chatId, text)` | `Message` | Ativo |
| **Google Gemini API** | Chat Completion / Tool Calling (`spring-ai-starter-model-google-genai`) | `ChatClient` (`TransactionController.java:62`, `TelegramMessageHandler.java:119`) | API Key (`${GENAI_KEY}`) | Prompt (`system.st` + texto do usuário + schemas `@Tool`) | Texto + chamadas de `@Tool` | Ativo |

---

## 7. Endpoints Expostos pela Própria `SmartApi`

| Método & Rota | Arquivo & Linha | Auth Própria | Descrição |
| :--- | :--- | :--- | :--- |
| `POST /transactions/login` | `TransactionController.java:80-95` | **Nenhuma** | Autentica na `Auth.Api`, salva tokens no Redis sob `chatId` e retorna `{ success, data: { token } }`. |
| `POST /transactions/ai` | `TransactionController.java:56-77` | **Nenhuma** | Recebe `file` (`multipart/form-data`) + `chatId`, transcreve, aciona Gemini + `@Tool` e retorna `201` ou erro. |
| `GET /actuator/health` | `application.yml:33-37` | Nenhuma | Health check do Spring Boot Actuator (Render / Docker). |
| `GET /swagger-ui/index.html` | `SwaggerConfig.java` (`springdoc 3.0.3`) | Nenhuma | Documentação interativa OpenAPI *(exposta em todos os ambientes, inclusive produção)*. |
