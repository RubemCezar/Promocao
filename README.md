# Promoção
App Android pessoal de monitoramento de preços (Kotlin, Compose, Room, WorkManager).

- Checagem a cada 6 h e botão "Verificar agora".
- Lê só preço estruturado da página (JSON-LD ou metadados). Se não achar, mostra "Falhou".
- Amazon não é lida pelo app: alerta pelo Keepa, com atalho no cartão. Links curtos (a.co, amzn.to) são convertidos pelo redirecionamento.
- Compilar: `gradle :app:testDebugUnitTest :app:assembleDebug` (Gradle 8.14, JDK 17+, SDK 35).
- Atualização: cada envio à `main` gera uma Release; o app mostra o botão Atualizar. A chave fica só no segredo `KEYSTORE_B64`, nunca no repositório.
