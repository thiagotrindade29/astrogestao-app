# Histórico de Versões — AstroGestão

Todas as versões relevantes do aplicativo são registradas aqui utilizando **Versionamento Semântico (`MAJOR.MINOR.PATCH`)** alinhado ao `versionName` e `versionCode` em `app/build.gradle.kts` e às tags `v*` do GitHub Actions.

## [1.1.1] (Build 3)
### Corrigido
- **Entrada em casa compartilhada exige o código de convite**: antes, uma conta que soubesse o identificador da casa conseguia entrar sem convite. Agora o app grava o código usado no perfil (`joinInviteCode`) no mesmo lote da entrada, e as regras do Firestore o comparam com o código atual da casa.
- **Morador removido perde o acesso na hora**: as regras passaram a consultar a lista de moradores no documento da casa, em vez da cópia em cada produto, movimentação ou compra. Antes, quem era removido de uma casa de duas pessoas continuava lendo e apagando os dados.
- **Novo código de convite ao remover morador**: quando o dono remove alguém conectado, o app gera um código novo, e o código antigo deixa de servir para entrar.
- **Quem entra vê os dados imediatamente**: as consultas não filtram mais por `memberUids`, então o novo morador não precisa esperar outro morador abrir o app.

### Atenção
- Esta versão depende das regras do Firestore publicadas em 03/12/2026. Versões anteriores do app continuam lendo os dados, mas não conseguem entrar em uma casa pelo convite.

## [1.1.0] (Build 2)
### Adicionado
- **Categoria de Consumo Único (`singleConsumption`)**: novo tipo de categoria (incluindo o setor padrão *Consumo Único* e chave configurável em qualquer categoria) para lanches e itens consumidos na hora ou em poucos dias.
- Itens vinculados a uma categoria de consumo único são contabilizados nos gastos e movimentações, mas **não geram alertas, selos de "Estoque baixo" nem aparecem na Lista de Reposição**.
- **Verificação remota de versão**: compara a `versionName` instalada com o documento `appConfig/android` no Firestore e exibe aviso quando houver nova versão disponível (além do botão manual em *Mais*).
- **Notificação semanal de estoque baixo (WorkManager)**: verifica semanalmente no Firestore os itens abaixo do estoque mínimo (excluindo categorias *Consumo Único*) em segundo plano e envia um lembrete discreto de reposição, com controle para ativar/desativar em *Mais*.
- **Controle de versão e higiene de repositório**: início do histórico formal (`CHANGELOG.md`), atualização para `v1.1.0` (Build `2`) e `.gitignore` configurado para ignorar imagens de teste em `public/assets/aistudio/` e logs temporários (`*-debug.log`, `*.log.txt`).

### Melhorado & Corrigido (Sprint 1 — Pré-Play Store)
- **Privacidade & Exclusão de Conta**: nova seção *Privacidade & Conta* em *Mais* com Política de Privacidade transparente e fluxo completo de exclusão definitiva de conta (reautenticação Google/Senha, remoção de dados no Firestore e limpeza local).
- **Notificações em segundo plano preservadas**: corrigido o desbloqueio inicial para não encerrar o token do Firebase ao abrir o app, permitindo que o lembrete semanal via WorkManager funcione continuamente.
- **Concorrência & Integridade na Nuvem**: reserva atômica de códigos `AST-XXXX` (`nextProductSeq`) e movimentações via transações Firestore, além de restauração/backup não destrutiva e limpeza automática do Room após migração para nuvem.
- **Tema Escuro & Acessibilidade**: contraste ajustado para valores negativos (`PrataNiquelLight` sobre `AzulSideralSurface`) e áreas de toque mínimas de 48dp em ações secundárias.
- **Desempenho & Build de Release**: cache preguiçoso (`lazy`) e `java.time` no `AstroUiState`, leitura de XML em I/O, limpeza automática de fotos temporárias da câmera, remoção de código legado não utilizado e R8/ProGuard ativado para `release`.
- **Importador de NF-e / Cupom**: fluxo redesenhado para usuários leigos com foco direto na chave de acesso de 44 dígitos, contador de dígitos, mensagens de erro em linguagem simples com ações rápidas e botão para descartar/excluir importações em andamento.

## [1.0.1] (Build 1)
### Base
- Sincronização em nuvem via Firebase Authentication (Google Sign-In) e Cloud Firestore com espaço individual ou familiar.
- Dashboard de estoque, Modo Mercado (Frente de Caixa), leitor de código de barras, análise financeira, auditoria de movimentações e backup/restauração em JSON.
