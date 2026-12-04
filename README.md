# AstroGestão — ERP Doméstico (Android)

Aplicativo Android em Kotlin e Jetpack Compose para controle de estoque doméstico, compras de mercado em tempo real, leitura de código de barras, importação de NFC-e e análise financeira da casa.

## Funcionalidades

- **Acesso & Segurança na Nuvem**: Tela cósmica com login por **E-mail e Senha** (`Entrar`, `Criar Conta` e recuperação de senha) e **Google Sign-In** via Firebase Authentication, abertura sempre na tela de login e desconexão automática após 1 hora de inatividade. Dados sincronizados em tempo real no Cloud Firestore com suporte a espaço individual ou compartilhado em família.
- **Dashboard Integrado (Visão Geral do Estoque)**:
  - KPIs em tempo real: Total de Produtos, Valor Estimado Total (`R$`), Itens em Reposição e Alertas de Vencimento Próximo (30 dias).
  - Lista automática de **Compras / Reposição** para itens com saldo igual ou abaixo do mínimo configurado, com ação rápida `+ Repor`.
  - Painel de **Próximos do Vencimento (30 dias)** com contagem regressiva.
- **Modo Mercado (Frente de Caixa / Assistente em Tempo Real)**:
  - Leitor de código de barras via câmera (`CameraX` + `ML Kit Barcode Scanning`) e entrada manual rápida.
  - **Código Único Canônico (`AST-XXXX`) + Anti-duplicação**: cada produto recebe um código interno único e mantém uma tabela de códigos vinculados (`ProductAliasEntity`) para diferentes mercados. Ao bipar ou importar um código desconhecido, a busca normalizada por nome vincula ao mesmo item existente em vez de duplicar o cadastro.
  - Comparação automática do preço na prateleira contra o último preço pago e opção **Guardar itens no estoque ao finalizar** (ON = atualiza saldo e auditoria; OFF = grava apenas o gasto na análise financeira).
- **Importação de Cupom Fiscal / NFC-e**: Consulta via portal SEFAZ regional (incluindo SC `sat.sef.sc.gov.br`), leitura de URL/QR Code, chave de 44 dígitos ou upload de arquivo `.xml`.
- **Gestão de Produtos (CRUD)**: Busca em tempo real por nome, código único `AST-XXXX` ou código de barras, filtro por categoria colorida e chave **Somente estoque baixo**.
- **Análise Financeira**: Valor patrimonial em casa, total gasto em compras, consumo estimado, histórico de compras do Modo Mercado e gráficos em Compose `Canvas`.
- **Movimentações com Auditoria & Categorias**: Registro de `Entrada`, `Saída` e `Ajuste de Saldo` com saldo anterior/atual, motivo, autor e setores coloridos da casa.

## Segurança & Build no GitHub Actions

- Para compilar localmente, use o Gradle Wrapper do repositório (`./gradlew :app:assembleDebug`, ou `gradlew.bat` no Windows), com JDK 21 e Android SDK 36. Não é preciso instalar o Gradle.
- `app/google-services.json` é ignorado no Git (`.gitignore`); use `app/google-services.example.json` apenas como referência estrutural sem credenciais (o arquivo real vem do Console do Firebase).
- Para compilar o APK no GitHub Actions, adicione o secret `GOOGLE_SERVICES_JSON_BASE64` (conteúdo do `app/google-services.json` em Base64) em **Settings > Secrets and variables > Actions**.
- Assinatura de release: os secrets `ANDROID_KEYSTORE_BASE64` (keystore em Base64), `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` e `ANDROID_KEY_PASSWORD` são obrigatórios para publicar uma tag `v*`. Sem eles o workflow falha, porque um APK assinado com outra chave não atualiza o app já instalado. O workflow também confere a impressão digital SHA-256 do certificado (`03d3561c…6a3e`). Para assinar localmente, defina `ANDROID_KEYSTORE_PATH` e as mesmas variáveis de senha antes de rodar `assembleRelease`.
- Nunca versione a keystore (`*.jks`, `*.keystore`) nem as senhas. Perder a keystore impede publicar atualizações assinadas com a mesma chave.
