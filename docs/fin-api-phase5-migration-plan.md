# Diagnóstico e Plano de Migração — Fase 5 da `Fin-API` (`docs/fin-api-phase5-migration-plan.md`)

> **Propósito:** Cruzar todas as chamadas HTTP e DTOs que a **SmartApi** realiza hoje contra a `Fin-API` em relação ao checklist oficial da Fase 5 (*Expand & Contract*, Issue #16 da `Fin-API`: `fin-api/docs/smart-api-migration-checklist.md`), estabelecendo um plano priorizado de migração **sem alterar código de produção ainda**.

---

## 1. Diagnóstico Atual: Chamadas da `SmartApi` vs. Checklist Fase 5 (`Fin-API`)

### 1.1 Mapa de Rotas Consumidas (Estado Real em `IFinanceClient.java`)

| Operação | Uso Atual na `SmartApi` (Arquivo & Linha) | Rota Legada (`Fin-API`) | Rota Canônica EN (`Fin-API`) | Status da Migração |
| :--- | :--- | :--- | :--- | :--- |
| **Criar Lançamento Avulso** | `IFinanceClient.java:27-29` (`POST api/transacoes/novo`) chamado por `TransactionService.java:54` | `POST /api/transacoes/novo` | `POST /api/transactions` + header `Idempotency-Key` | **OBRIGATÓRIO MIGRAR** (emite `Deprecation: true` + log `LegacyEndpoint=true` no Loki) |
| **Listar por Período** | `IFinanceClient.java:31-32` (`GET api/transacoes/periodo`) — declarado, não chamado (`TransactionService.java:74` lança `UnsupportedOperationException`) | `GET /api/transacoes/periodo` | `GET /api/transactions/period?startDate=&endDate=&walletId=` | **OBRIGATÓRIO MIGRAR + CORRIGIR** (falta wrapper `ExternalApiResponse<List<TransactionResponse>>` e query params) |
| **Listar Categorias** | `IFinanceClient.java:34-35` (`GET api/categories`) chamado por `TransactionService.java:82` | `GET /api/categories` | `GET /api/categories` | **Já na rota canônica** — `CategoryDTO(id, name)` já usa campos em inglês (`id`, `name`). Se expandir, usar `icon`, `colorId`, `color` (nunca `icone`/`corId`/`cor`). |
| **Perfil do Usuário** | *Não consumido hoje* | `GET /api/usuarios` | `GET /api/users/me` | Sem impacto atual; se adotar, usar `/api/users/me` (`name`). |
| **Ícones / Cores / Atualizar Categoria** | *Não consumido hoje* | `GET /api/categories/icones\|cores`, `PUT /api/categories/atualizar/{id}` | `GET /api/categories/icons\|colors`, `PUT /api/categories/{id}` | Sem impacto atual; usar apenas rotas EN se implementar gestão de categorias. |
| **Health Check (`Fin-API`)** | *Não consumido hoje* | `GET /api/transacoes/health` | `GET /health` | Sem impacto atual; se adicionar health indicator da `Fin-API`, usar `/health`. |

---

### 1.2 Gap de Contratos JSON (Request & Response DTOs)

#### A. Request de Criação (`TransactionRequest.java` vs. `CreateTransactionV2Request` em `Fin-API`)
| Campo na `SmartApi` (`TransactionRequest.java:11-21`) | Campo na `Fin-API` (`CreateTransactionV2Request` em `TransactionContracts.cs:80-115`) | Gap / Ação Necessária |
| :--- | :--- | :--- |
| `id` (`String`, sempre `null`) | *(não existe)* | Remover do request. |
| `type` (`@JsonFormat(NUMBER)` `TransacaoType`) | `type` (`TransacaoType`: `0=Renda`, `1=Despesa`) | Manter compatibilidade numérica (`0`/`1`). |
| `description` (`String`, mapeado de `ai.titulo()`) | `description` (`String`, 2..255 chars) | Compatível (`CreateTransactionV2Request` usa `Description`). |
| `amount` (`BigDecimal`) | `amount` (`decimal`) | Compatível. |
| `categoryId` (`String`) | `categoryId` (`string`) | Compatível. |
| `transactionDate` (`LocalDateTime`) | `transactionDate` (`DateTime`) | Compatível. |
| `isRecurring`, `parcelas`, `parcelaAtual` | **Removidos** de `POST /api/transactions` | **Quebra de paradigma:** `POST /api/transactions` cria apenas lançamentos avulsos (`IsRecurring = false`). Parcelamentos devem ir para `POST /api/installments` e recorrências para `POST /api/recurrences`. |
| *(ausente)* | `walletId` (`string?`) | Adicionar para suportar carteiras via `/api/wallets/resolve`. |
| *(ausente)* | `creditCardId` (`string?`) | Adicionar para compras no cartão via `/api/cards/resolve`. |
| *(ausente)* | `status` (`TransactionStatus?`) | Opcional (`Settled`, `Pending`, etc.). |
| *(ausente)* | `origin` (`EntryOrigin?`) | Enviar origem explícita de IA/Telegram (ex.: `VoiceAi` / `TelegramBot`, conforme enum da `Fin-API`) em vez de cair no default `ManualWeb`. |
| *(ausente — header)* | `Idempotency-Key` (`@RequestHeader`) | **Obrigatório enviar** UUID por intenção de lançamento para garantir idempotência na `Fin-API`. |

#### B. Response de Transação (`TransactionResponse.java` vs. `TransactionResponse` em `Fin-API`)
| Campo Atual na `SmartApi` (`TransactionResponse.java:10-21`) | Campo Canônico EN (`TransactionContracts.cs:7-30`) | Impacto ao Migrar para `/api/transactions` |
| :--- | :--- | :--- |
| `id`, `userId`, `type` | `id`, `userId`, `type` | Compatível. |
| `titulo` | **`title`** | **QUEBRA `isValid()`** (`TransactionResponse.java:25`: `titulo != null` falhará!). |
| `valor` | **`amount`** | **QUEBRA `isValid()`** (`valor != null` falhará!). |
| `categoriaId` | **`categoryId`** | **QUEBRA `isValid()`** (`categoriaId != null` falhará!). |
| `dataMovimentacao` | **`transactionDate`** | **QUEBRA `isValid()`** (`dataMovimentacao != null` falhará!). |
| `isRecurring` | *(removido)* | Substituído por `recurrenceRuleId` / `installmentPlanId`. |
| `parcelas` | **`installments`** | Renomear campo. |
| `parcelaAtual` | **`currentInstallment`** | Renomear campo. |
| *(ausentes)* | `nature`, `status`, `origin`, `competence`, `walletId`, `invoiceId`, `creditCardId`, `creditCardName`, `installmentPlanId`, `recurrenceRuleId`, `relatedTransactionId`, `category` | Adicionar campos relevantes conforme evolução das tools. |

#### C. Prompt e DTO de IA (`system.st` + `TransactionAiDTO.java`)
- `system.st:35-40` instrui o Gemini a preencher `recorrenciaType` e `recorrenciaEndDate`, mas esses campos **nem existem** em `TransactionAiDTO.java:8-17`.
- Ao migrar para a Fase 5, o `system.st` deverá diferenciar claramente:
  1. **Lançamento avulso** → tool `register-transaction` (`POST /api/transactions`)
  2. **Compra parcelada** → tool `create-installment-plan` (`POST /api/installments`)
  3. **Assinatura / recorrência** → tool `create-recurrence` (`POST /api/recurrences`)

---

## 2. Oportunidades de Uso dos Novos Endpoints da `Fin-API` (Fases 0–4)

A `Fin-API` já oferece endpoints *AI-Ready* que elevam drasticamente a utilidade da `SmartApi` no Telegram/Voz:

| Fase `Fin-API` | Endpoints Disponíveis | Oportunidade de `@Tool` / Fluxo na `SmartApi` | Valor para o Usuário |
| :--- | :--- | :--- | :--- |
| **Fase 1 (Carteiras)** | `GET /api/wallets/resolve?query=...`, `GET /api/wallets`, `POST /api/wallets/transfer` | Tool `resolve-wallet` + `transfer-between-wallets` | Entender *"paguei 50 no Pix do Nubank"* ou *"transferi 200 da conta corrente pra poupança"*. |
| **Fase 2A (Cartões e Faturas)** | `GET /api/cards/resolve?query=...`, `GET /api/cards/{id}/invoices/timeline`, `POST /api/invoices/pay` | Tool `resolve-credit-card` + `get-card-invoice` | Entender *"comprei 300 no cartão Inter"* (alocando na fatura correta) ou *"quanto está minha fatura do Nubank?"*. |
| **Fase 1 (Parcelamentos)** | `POST /api/installments`, `GET /api/installments`, `DELETE /api/installments/{id}` | Tool `register-installment-purchase` | Substituir `parcelas` legado: *"comprei um fone de 600 em 6x no cartão Inter"*. |
| **Fase 1 (Recorrências)** | `POST /api/recurrences`, `GET /api/recurrences/subscriptions-summary`, `GET /api/recurrences/projection` | Tool `register-recurrence` + `list-subscriptions` | Entender *"assinei Spotify por 21,90 todo dia 10"* ou *"quanto gasto com assinaturas por mês?"*. |
| **Fase 0/5 (Consultas & Estornos)** | `GET /api/transactions/balance-summary`, `GET /api/transactions/period`, `GET /api/transactions/monthly-summary`, `POST /api/transactions/refund` | Corrigir `list-transactions-by-period` + novas tools `get-balance-summary`, `register-refund` | Responder *"qual meu saldo atual?"*, *"quanto gastei essa semana?"*, *"estornaram 45 reais do iFood"*. |
| **Fase 3 (Relatórios)** | `GET /api/reports/net-worth`, `cash-flow-forecast`, `financial-health`, `comparative` | Tool `get-financial-health` / `get-cash-flow-forecast` | Responder *"como está minha saúde financeira este mês?"* ou *"vou fechar o mês no azul?"*. |
| **Fase 4 (Orçamentos & 50/30/20)** | `GET /api/budgets`, `GET /api/budgets/allocation-rule/summary` | Tool `get-budget-status` | Responder *"quanto ainda posso gastar em Alimentação este mês?"* ou *"como está meu 50/30/20?"*. |

---

## 3. Plano Priorizado de Migração (Sem Implementação Ainda)

### Onda 0 — Desbloqueadores Críticos de Correção (Pré-requisito de Produção)
Antes de qualquer migração de contrato, corrigir os bugs **P0** que quebram multi-usuário e sessão:
1. Remover `chatId = 1L` hardcoded em `TransactionService.listCategories()` (`TransactionService.java:80-81`) e propagar `chatId` + `finally { clear() }` em `TransactionController.createTransaction()` (`TransactionController.java:56-77`).
2. Corrigir `AuthService.hasVinculedUser()` (`AuthService.java:51-53`) para considerar `refreshToken` no Redis e corrigir deserialização/rotação de `RefreshTokenResponse` (`RefreshTokenResponse.java` + `AuthService.java:46`).
3. Corrigir `NullPointerException` em `TransactionController.java:69` quando `holder.get() == null` e desabilitar/implementar a tool quebrada `list-transactions-by-period`.
4. Adicionar proteção/autenticação aos endpoints REST (`/transactions/*`) e remover vazamento de `GENAI_KEY` / stack traces.

### Onda 1 — Migração Obrigatória Fase 5 (*Destrava o Contract da Issue #16 na `Fin-API`*)
Objetivo: **zerar chamadas legadas da `SmartApi` no Grafana/Loki** (`{app="fin-api"} |= "Endpoint legado utilizado" | json | LegacyEndpoint="true"`):
1. Atualizar `IFinanceClient`:
   - `POST api/transacoes/novo` → `POST api/transactions` com `@RequestHeader("Idempotency-Key") String idempotencyKey`.
   - `GET api/transacoes/periodo` → `GET api/transactions/period` com `@RequestParam` (`startDate`, `endDate`, `walletId`) e retorno `ExternalApiResponse<List<TransactionResponse>>`.
2. Atualizar `TransactionRequest` para espelhar `CreateTransactionV2Request` (remover `id`, `isRecurring`, `parcelas`, `parcelaAtual`; adicionar `walletId`, `creditCardId`, `status`, `origin`).
3. Atualizar `TransactionResponse` para os campos em inglês (`title`, `amount`, `categoryId`, `transactionDate`, `installments`, `currentInstallment`, `walletId`, `creditCardId`, `invoiceId`, etc.) e atualizar `isValid()`.
4. Adicionar geração de `Idempotency-Key` (UUID) em `TransactionService.registerTransaction` e propagação de `X-Correlation-Id` em `FinanceClientConfig`.
5. Atualizar `system.st` removendo instruções de `recorrenciaType`/`recorrenciaEndDate` no lançamento avulso.
6. Adicionar testes unitários (JUnit 5 + Mockito) validando serialização/deserialização dos novos contratos e retry 401 com mesmo `Idempotency-Key`.
7. Validar no Loki por 7 dias após deploy em produção (`0` chamadas legadas) para liberar o PR de **Contract** na `Fin-API`.

### Onda 2 — Recursos *AI-Ready* das Fases 1 e 2A (`Wallets`, `Cards`, `Installments`, `Recurrences`)
1. Integrar `GET /api/wallets/resolve` e `GET /api/cards/resolve` como `@Tool`s auxiliares (ou pré-resolução) para preencher `walletId` / `creditCardId`.
2. Criar `@Tool` `register-installment-purchase` (`POST /api/installments`) e `register-recurrence` (`POST /api/recurrences`) com `Idempotency-Key`.
3. Implementar de fato `list-transactions-by-period` (`GET /api/transactions/period`) e `get-balance-summary` (`GET /api/transactions/balance-summary`).

### Onda 3 — Inteligência Analítica (Fases 3 e 4) e Modernização de Auth/Áudio
1. Expor `@Tool`s de leitura para `Reports` (`/api/reports/financial-health`, `cash-flow-forecast`) e `Budgets` (`/api/budgets`, `/api/budgets/allocation-rule/summary`).
2. Substituir `AudioTranscriber` (script Python local `faster-whisper`) por transcrição nativa (ex.: Gemini multimodal áudio ou serviço dedicado) para funcionar em produção Linux/Docker sem quebrar.
3. Planejar migração de `IAuthClient` dos endpoints legados `v1` (`POST /api/auth/login`, `POST /api/auth/refresh-token`) para fluxo suportado pelo `Identix / Auth.Api` (evitando tráfego de `email:senha` em texto puro no chat do Telegram — ex.: link de autorização OAuth2/PKCE vinculado ao `chatId`).
