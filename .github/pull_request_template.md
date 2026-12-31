## 📌 Resumo
<!-- Descreva de forma objetiva o que foi alterado e qual problema resolve. -->

## 🎯 Tipo de Alteração
- [ ] `feat` (Nova funcionalidade / `@Tool` / fluxo Telegram / integração)
- [ ] `fix` / `hotfix` (Correção de bug)
- [ ] `refactor` (Refatoração sem mudança de comportamento)
- [ ] `docs` (Documentação / `CONTEXT.md` / `docs/`)
- [ ] `test` (Testes unitários ou de integração `*IT.java`)
- [ ] `perf` (Otimização de prompts, cache Redis ou chamadas HTTP)
- [ ] `chore` (Dependências Maven, Docker, `entrypoint.sh`, configs, CI)
- [ ] `release` (Consolidação `preview` → `main`)

## 🔄 Camadas e Componentes Impactados
<!-- Ex: domain, application (TransactionService, AuthService, system.st), infraestructure (IFinanceClient, IAuthClient, TransactionController, TelegramMessageHandler, TokenStore) -->
- 

## 🧪 Como foi testado
- [ ] Compilação Maven (`.\mvnw.cmd clean compile`) sem erros
- [ ] Testes automatizados executados (`.\mvnw.cmd test`) *(quando aplicável)*
- [ ] Testado manualmente via Bot do Telegram (texto e/ou voz)
- [ ] Testado manualmente via REST / Swagger (`/transactions/login`, `/transactions/ai`)

## 🔗 Contratos com `Fin-API` e `Identix / Auth.Api`
<!-- Informe se houve alteração de rotas, DTOs ou headers enviados para Fin-API / Auth.Api. -->
- [ ] Sem adição de chamadas a rotas legadas em PT-BR da `Fin-API` (`/api/transacoes/*`, `/api/usuarios`)
- [ ] Cabeçalhos `Authorization`, `Idempotency-Key` (em `POST` de escrita) e `X-Correlation-Id` verificados *(quando aplicável)*
- [ ] Compatível com os contratos atuais de `Identix / Auth.Api` e `Fin-API`

## 🔒 Segurança e Confiabilidade
- [ ] Sem chaves de API (`GENAI_KEY`), tokens de bot (`TELEGRAM_BOT_TOKEN`), credenciais ou senhas hardcoded no diff
- [ ] Sem vazamento de dados sensíveis ou stack traces em logs (`System.out.println` / `printStackTrace`) ou respostas HTTP
- [ ] `TelegramContext.clear()` e `ToolResultHolder.clear()` garantidos em blocos `finally` nos fluxos alterados

## ✅ Governança e Documentação AI-First
- [ ] Branch base correta (`preview` para entregas normais; `main` apenas para `release`/`hotfix`/`docs`) e commits atômicos em Conventional Commits
- [ ] `CONTEXT.md` raiz, `CONTEXT.md` da(s) camada(s) impactada(s) (`domain/`, `application/`, `infraestructure/`) e `docs/flows.md` atualizados caso algum fluxo, `@Tool`, prompt, endpoint ou contrato tenha mudado
- [ ] Notas de deploy / novas variáveis de ambiente (`application.yml`, Render, Docker, Redis) documentadas *(se houver)*
