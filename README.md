# Promoção
App Android pessoal de monitoramento de preços (Kotlin, Compose, Room, WorkManager).

- **Buscar nas lojas**: acha o produto pelo nome (ou por voz) no Google Shopping, pela SerpApi, com a chave do próprio usuário. Mostra as lojas pelo total com frete e monitora 1 vez por dia, para poupar a cota.
- **Link de loja**: checagem a cada 6 h e botão "Verificar agora". Lê só preço estruturado da página (JSON-LD ou metadados). Se não achar, mostra "Falhou"; nunca adivinha.
- **Mercado Livre**: só links de catálogo (`/p/MLB…`), pela API oficial, com a chave do próprio usuário.
- **Amazon**: link da amazon.com.br lido pela SerpApi, 1 busca por dia; vale o menor preço novo com frete grátis, em qualquer prazo. Sem chave, o alerta fica com o Keepa. Links curtos (a.co, amzn.to) são convertidos pelo redirecionamento.
- As chaves ficam só no celular e fora do backup.
- Compilar: `gradle :app:testDebugUnitTest :app:assembleDebug` (Gradle 8.14, JDK 17+, SDK 35).
- Atualização: cada envio à `main` gera uma Release; o app mostra o botão Atualizar. A chave de assinatura fica só no segredo `KEYSTORE_B64`, nunca no repositório.
