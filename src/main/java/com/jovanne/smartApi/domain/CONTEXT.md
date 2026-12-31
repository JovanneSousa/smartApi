# CONTEXT.md — Camada `domain` (`com.jovanne.smartApi.domain`)

> **Camada:** Entidades, Enums, Contratos de Serviço e Exceções de Integração | **Leitura AI-First**
> Voltar ao índice raiz: [../../../../../../CONTEXT.md](../../../../../../CONTEXT.md)

---

## 1. Propósito e Responsabilidade

Agrupa os modelos centrais do domínio (`entities`), os contratos de serviço (`interfaces`) e a hierarquia tipada de exceções retornadas por APIs externas (`exceptions/apiExceptions`).

---

## 2. Mapa de Arquivos

### 2.1 `domain/entities/`
| Arquivo | Tipo | Uso Real no Código |
| :--- | :--- | :--- |
| `TransacaoType.java` | `enum` (`RENDA`, `DESPESA`) | Usado em `TransactionAiDTO`, `TransactionRequest` (serializado como número: `0`/`1`) e `TransactionResponse`. |
| `RennovationResult.java` | `enum` (`SUCCESS`, `LOGIN_REQUIRED`) | Retorno de `AuthService.refreshToken(Long chatId)` para controlar fluxo de reautenticação. |
| `Token.java` | `record` (`accessToken`, `refreshToken`, `expiresIn`, `userToken`) | Usado na deserialização de `LoginResponse` (`Auth.Api`). |
| `UserToken.java` | `record` (`id`, `name`) | Aninhado em `Token`. |
| `RecorrenciaType.java` | `enum` (`Mensalmente`, `Anualmente`) | **Não referenciado** em produção atualmente (resquício de modelagem anterior). |
| `Transaction.java` | `class` (`@Getter`, `@AllArgsConstructor`) | **Não referenciado** em produção atualmente. |
| `Category.java` | `enum` (`GROCERIES`, `PHARMA`, `AUTO`, `OTHERS`) | **Não referenciado** em produção (importado sem uso em `TransactionRequest.java:5`). |
| `Claim.java` | `record` (`value`, `type`) | **Não referenciado** em produção atualmente. |

### 2.2 `domain/interfaces/`
| Interface | Implementação | Observação |
| :--- | :--- | :--- |
| `IAuthService` | `AuthService` | `executeLogin(LoginDTO)`, `refreshToken(Long)`, `hasVinculedUser(Long)`. |
| `ITokenService` | `TokenStore` | Contrato Redis (`saveToken`, `saveRefreshToken`, `getToken`, `getRefreshTokenByChatId`, `hasToken`, `deleteAll`). **Nota:** consumidores injetam `TokenStore` concreto em vez da interface. |
| `ITransactionService` | `TransactionService` | `registerTransaction(TransactionAiDTO)`, `listTransactionsByPeriod()`, `listCategories()`. |
| `IAudioTranscriptionService` | `AudioTranscriber` | `transcribe(Resource, MimeType)` e `transcribe(Resource)` para transcrição multimodal de áudio. |

### 2.3 `domain/exceptions/`
- `InvalidAudioException`: exceção de domínio para áudios vazios, acima do limite (10 MB) ou com formato/MIME type não suportado (mapeada para `400 Bad Request` no REST e mensagem amigável no Telegram).
- `apiExceptions/ApiClientException` (base, `RuntimeException` com `statusCode` e `ApiErrorResponse`).
- Especializações lançadas pelo `ApiErroDecoder`: `ApiBadRequestException` (400), `ApiUnauthorizedException` (401), `ApiForbbidenException` (403 — grafia com dois `b`), `ApiNotFoundException` (404), `ApiServerErrorException` (500).

---

## 3. Pontos de Atenção e Débitos Conhecidos

- **Vazamento de camada (`domain` → `infraestructure` / `application`):**
  - `ITransactionService.java:6` importa `infraestructure.http.response.external.TransactionResponse`.
  - `ApiClientException.java:3` importa `infraestructure.http.response.external.ApiErrorResponse`.
  - `IAuthService.java:4` e `ITransactionService.java:3-5` importam DTOs de `application`.
- **NPE defensivo em `ApiClientException.getListOfErrors()`:** linha 22 checa `errorResponse.errors() == null`, mas não checa `errorResponse == null` (pode lançar NPE se construído com `errorResponse = null`, como em `AuthService.java:62` via `ApiServerErrorException(String)`).
- **Código morto:** `Category`, `Claim`, `RecorrenciaType` e `Transaction` não são utilizados em nenhum fluxo ativo.
