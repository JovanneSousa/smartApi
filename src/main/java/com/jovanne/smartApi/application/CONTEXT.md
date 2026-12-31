# CONTEXT.md — Camada `application` (`com.jovanne.smartApi.application`)

> **Camada:** Casos de Uso, `@Tool`s do Spring AI, Transcrição de Áudio, DTOs e `ToolResultHolder` | **Leitura AI-First**
> Voltar ao índice raiz: [../../../../../../CONTEXT.md](../../../../../../CONTEXT.md)

---

## 1. Propósito e Responsabilidade

Contém os serviços de aplicação (`AuthService`, `TransactionService`, `AudioTranscriber`), os DTOs usados na fronteira entre IA/Telegram/REST (`dtos/`), e o mecanismo `ThreadLocal` (`tool/`) que captura o resultado estruturado das execuções de `@Tool` pelo Spring AI.

---

## 2. Mapa de Componentes

### 2.1 Serviços (`application/services/`)

| Classe | Interface | `@Tool`s Expostas | Responsabilidades Reais |
| :--- | :--- | :--- | :--- |
| `TransactionService` | `ITransactionService` | `register-transactions`, `list-transactions-by-period` *(não implementada)* | Converte `TransactionAiDTO` → `TransactionRequest`, chama `IFinanceClient.createTransaction` com `executeWithRetry` (retry 401), grava `ToolResult` em `ToolResultHolder`. Lista categorias via `IFinanceClient.getCategories`. |
| `AuthService` | `IAuthService` | `execute-login` *(chamada diretamente por REST/Telegram, não registrada no `ChatClient`)* | Chama `IAuthClient.executeLogin` e `IAuthClient.refreshToken`, persiste tokens no Redis (`TokenStore`) e verifica sessão (`hasVinculedUser`). |
| `AudioTranscriber` | `TranscriptionModel` (Spring AI) | — | Salva áudio em arquivo temporário `.m4a`, executa `ProcessBuilder("python", scriptPath, tempFile)` (script `faster-whisper`) e remove o temporário em `finally`. `call(...)` lança `UnsupportedOperationException`. |

### 2.2 DTOs (`application/dtos/`) e Tool State (`application/tool/`)
- `TransactionAiDTO`: schema recebido do Gemini (`type`, `titulo`, `valor`, `categoriaId`, `dataMovimentacao`, `isRecurring`, `parcelas`, `parcelaAtual`).
- `CategoryDTO`: `(id, name)` + helper `formatSystemPrompt(List<CategoryDTO>)` → `"id - name, ..."`.
- `LoginDTO`: `(chatId, email, password, system)`.
- `UserDataDTO`: `(jwt, refreshToken, email)` — nota: `AuthService.java:67` passa `userToken().name()` no campo `email`.
- `ToolResult`: record `(statusCode, success, message, errors)` com fábricas `ok(...)` e `error(...)`.
- `ToolResultHolder`: bean singleton com `static final ThreadLocal<ToolResult> RESULT`.

### 2.3 Prompts (`src/main/resources/prompts/`)
- `system.st`: System Prompt principal injetado em `TransactionController` e `TelegramMessageHandler` com placeholders `{currentDateTime}` e `{categories}`.
- `backup.st`: prompt antigo não referenciado.

---

## 3. Invariantes e Armadilhas Críticas (Evidências Reais)

1. **`chatId = 1L` hardcoded em `TransactionService.listCategories()` (`TransactionService.java:80-81`):** sobrescreve `TelegramContext` com `1L`, quebrando qualquer usuário cujo `chatId != 1` e contaminando a chamada subsequente de `registerTransaction` na mesma thread.
2. **`hasVinculedUser` checa apenas o Access Token (`AuthService.java:51-53`):** chama `tokenStore.hasToken(chatId)` (TTL 15 min) em vez de considerar `refreshToken:<chatId>` (TTL 8 dias), impedindo o fluxo de refresh automático no Telegram após 15 minutos de inatividade.
3. **Contrato incompatível no `refreshToken` (`AuthService.java:46`):** espera `response.data().token()` como `String` (`RefreshTokenResponse`), mas `Auth.Api` retorna objeto `Token` (igual ao `/login`) e também rotaciona o `refreshToken` (que não é salvo novamente no Redis).
4. **Tool não implementada exposta ao LLM (`TransactionService.java:74-77`):** `list-transactions-by-period` lança `UnsupportedOperationException`.
5. **Dependência externa de Python no `AudioTranscriber` (`AudioTranscriber.java:47-51`):** depende de `python` + `faster_whisper` + caminho Windows em `application.yml:39` (`C:/dev/backend/python/transcription/transcribe.py`), incompatível com o `Dockerfile` Linux atual. Além disso, `stderr` do processo não é lido/drenado (risco de deadlock de buffer se `faster-whisper` emitir warnings extensos).
6. **Sem `Idempotency-Key`:** `registerTransaction` não gera nem envia chave de idempotência ao `IFinanceClient`.
