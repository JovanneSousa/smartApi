# CONTEXT.md — Camada `infraestructure` (`com.jovanne.smartApi.infraestructure`)

> **Camada:** REST Controllers, Telegram Bot, OpenFeign Clients, Redis, Configs e Exception Handler | **Leitura AI-First**
> Voltar ao índice raiz: [../../../../../../CONTEXT.md](../../../../../../CONTEXT.md)

---

## 1. Propósito e Responsabilidade

Implementa todos os adaptadores de entrada (HTTP REST e Bot Telegram Long Polling) e saída (clientes OpenFeign para `Auth.Api` e `Fin-API`, cache Redis e configuração do Spring AI / Swagger).

---

## 2. Mapa de Componentes

### 2.1 Entrada HTTP (`infraestructure/http/controllers/` e `handlers/`)
- **`TransactionController` (`/transactions`):**
  - `POST /transactions/login`: recebe `LoginDTO`, autentica via `AuthService`, retorna `InternalApiResponse<{ token }>`.
  - `POST /transactions/ai` (`multipart/form-data`): recebe `file` + `chatId`, lista categorias, transcreve áudio via `TranscriptionModel`, invoca `ChatClient` (com `system.st` e `transactionService` como `@Tool`), retorna `201 Created` (`InternalAiApiResponse`) ou status de erro (`ErrorResponse`).
- **`GlobalExceptionHandler` (`@RestControllerAdvice`):**
  - `InvalidAudioException` → `400 Bad Request` (`ErrorResponse`).
  - `MaxUploadSizeExceededException` → `413 Payload Too Large` (`ErrorResponse`).
  - `ApiClientException` → retorna o `statusCode` original com `ErrorResponse`.
  - `Exception` → retorna `500` com `ex.getCause().getMessage()` (ou `ex.getMessage()`) e executa `ex.printStackTrace()`.

### 2.2 Entrada Telegram (`infraestructure/telegram/`)
- **`SmartApiBot`** (`LongPollingUpdateConsumer`): recebe lista de `Update`, define `telegramContext.setChatId(chatId)`, delega para `TelegramMessageHandler.handle(Message)` e limpa `telegramContext` no `finally`.
- **`TelegramMessageHandler`:** gerencia primeiro acesso (`email:senha` com `system = "fin"`), verificação de token/refresh, download seguro de áudio via `telegramClient.downloadFileAsStream(file)` (validando tamanho `<= 10 MB` antes do download, sem expor `TELEGRAM_BOT_TOKEN` em URLs), transcrição via `IAudioTranscriptionService` (Gemini multimodal), chamada ao `ChatClient` e envio de resposta via `OkHttpTelegramClient`.
- **`TelegramContext`:** bean singleton com `static final ThreadLocal<Long> CHAT_ID`.

### 2.3 Clientes HTTP OpenFeign (`infraestructure/http/clients/` e `config/`)
- **`IAuthClient`** (`url = ${api.auth.url}`, config: `ApiClientConfig`):
  - `POST api/auth/login` → `ExternalApiResponse<LoginResponse>`
  - `POST api/auth/refresh-token` → `ExternalApiResponse<RefreshTokenResponse>`
- **`IFinanceClient`** (`url = ${api.financeira.url}`, config: `FinanceClientConfig`, `ApiClientConfig`):
  - `POST api/transacoes/novo` → `ExternalApiResponse<TransactionResponse>` *(rota legada)*
  - `GET api/transacoes/periodo` → `List<TransactionResponse>` *(rota legada, sem envelope `ExternalApiResponse`, ainda não utilizada)*
  - `GET api/categories` → `ExternalApiResponse<List<CategoryDTO>>`
- **`FinanceClientConfig`:** `RequestInterceptor` que lê `telegramContext.getChatId()`, busca JWT no `TokenStore` e injeta `Authorization: Bearer <token>`.
- **`ApiClientConfig` + `ApiErroDecoder` + `BaseErrorDecoder`:** `Retryer.NEVER_RETRY` e decodificação de `{ "success": false, "errors": [...] }` para `ApiBadRequestException` (400), `ApiUnauthorizedException` (401), `ApiForbbidenException` (403), `ApiNotFoundException` (404), `ApiServerErrorException` (500) ou `ApiClientException`.

### 2.4 Persistência em Cache (`infraestructure/data/`)
- **`TokenStore`** (implementa `ITokenService`): usa `StringRedisTemplate` com prefixos `token:<chatId>` (TTL 15 min) e `refreshToken:<chatId>` (TTL 8 dias).

### 2.5 Configurações (`infraestructure/config/`)
- `ChatClientConfig`: registra bean `ChatClient` padrão (note que `TransactionController` e `TelegramMessageHandler` criam suas próprias instâncias a partir de `ChatClient.Builder`).
- `TelegramConfig`: registra `SmartApiBot` no `TelegramBotsLongPollingApplication` no startup.
- `SwaggerConfig`: metadados OpenAPI (`SmartApi v1.0.0`).

---

## 3. Pontos de Atenção e Armadilhas Críticas (Evidências Reais)

1. **`TransactionController.createTransaction` não propaga `chatId` nem limpa `ThreadLocal` (`TransactionController.java:56-77`):**
   - Recebe `@RequestParam Long chatId` e **não usa** o parâmetro! Não chama `telegramContext.setChatId(chatId)` nem limpa `telegramContext` / `holder` em bloco `finally`.
   - Acessa `holder.get().success()` diretamente (linha 69): se o LLM responder sem acionar nenhuma tool, dispara `NullPointerException`.
2. **Endpoints REST sem autenticação/autorização própria (`TransactionController.java:29-95`):**
   - `POST /transactions/ai` aceita qualquer `chatId` arbitrário via query/form param sem validar JWT ou ownership (risco de IDOR / abuso de cota do Gemini e lançamento na conta de outro `chatId` já logado no Redis).
   - `POST /transactions/login` retorna o JWT no corpo e vincula credenciais a qualquer `chatId` informado.
3. **Vazamento de informações sensíveis / logs não estruturados:**
   - `GlobalExceptionHandler.java` expõe mensagens internas de exceção (`ex.getCause().getMessage()`) na resposta HTTP 500 e chama `ex.printStackTrace()`.
   - `TelegramMessageHandler.java` ainda usa `System.out.println` em `handleText` em vez de SLF4J.
4. **Sem `X-Correlation-Id` e sem `Idempotency-Key`:** `FinanceClientConfig` injeta apenas `Authorization`, sem propagar `X-Correlation-Id` nem gerar `Idempotency-Key`.
5. **Segurança no Telegram (`TelegramMessageHandler.java:96-109`):** credenciais (`email:senha`) trafegam em texto puro no histórico do chat do Telegram e a mensagem do usuário não é deletada após o login.
6. **Divergência Redis Dev vs. Prod:** `compose.yml:4` exige `--requirepass minhaSenha`, mas `application.yml:14` mantém `password` comentado; `entrypoint.sh:6` sobe Redis sem senha dentro do próprio container da aplicação.
