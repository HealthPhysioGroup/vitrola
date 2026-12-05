# Vitrola — passo a passo

Leva uns 15 minutos, uma vez só. Tudo é grátis.

## 1. Criar o banco online (Supabase)

1. Entre em https://supabase.com e crie uma conta (pode usar a conta do GitHub ou do Google).
2. Clique em **New project**. Dê um nome (ex.: `vitrola`), crie uma senha para o banco (guarde-a, mas o app não usa) e escolha a região **South America (São Paulo)**.
3. Espere o projeto ficar pronto (1 a 2 minutos).
4. No menu da esquerda, abra **SQL Editor**, cole todo o conteúdo do arquivo `supabase-setup.sql` e clique em **Run**. Deve aparecer "Success".
5. Crie o seu login: menu **Authentication → Users → Add user → Create new user**. Digite seu e-mail e uma senha e marque **Auto Confirm User**.
6. Pegue os dados de conexão: **Project Settings → API** (ou o botão **Connect**). Copie:
   - **Project URL** (algo como `https://abcd1234.supabase.co`)
   - a chave **anon public** (ou **publishable**). Essa chave é feita para ficar no app. A chave **service_role / secret** nunca deve ser usada aqui.

Plano grátis: 1 GB para arquivos (umas 200 músicas de 5 MB) e até 50 MB por música.
Projetos grátis sem uso por 7 dias são pausados; é só entrar no site do Supabase e clicar em "Restore".

## 2. Colocar o app no ar (Netlify Drop)

1. Entre em https://app.netlify.com/drop e crie uma conta grátis.
2. Arraste a **pasta `vitrola-app` inteira** (já descompactada) para a página.
3. Em segundos aparece um endereço `https://algum-nome.netlify.app`. Esse é o seu app.
   Dá para trocar o nome em **Site configuration → Change site name**.

Para atualizar o app no futuro, abra o site no Netlify → **Deploys** e arraste a pasta de novo.

## 3. Usar no computador

1. Abra o endereço do app.
2. Preencha o Project URL, a chave anon, seu e-mail e a senha do passo 1.5.
3. Clique em **Enviar MP3** ou arraste as músicas para a página.

## 4. Instalar no celular e ouvir offline

1. No computador, clique no ícone de pessoa (canto de cima) → **Copiar link para o celular** e mande para você mesmo. Esse link já leva a conexão com o banco; no celular só falta e-mail e senha.
2. Abra o link no celular:
   - **iPhone:** no Safari, toque em Compartilhar → **Adicionar à Tela de Início**.
   - **Android:** no Chrome, toque nos três pontos → **Instalar app** (ou "Adicionar à tela inicial").
3. Abra a Vitrola pelo ícone e entre com e-mail e senha.
4. Para ouvir sem internet, baixe as músicas:
   - ⬇ ao lado de uma música baixa só ela;
   - **Baixar tudo** no topo de uma lista ou playlist;
   - ou no ícone de pessoa ligue **Baixar tudo automaticamente neste aparelho**.
5. A aba **Baixadas** mostra o que já está no celular. Sem internet, as músicas não baixadas ficam apagadas na lista.

Curtidas e playlists que você mexer sem internet são enviadas para a nuvem quando a conexão voltar.

## Bom saber

- Os downloads ficam guardados pelo navegador do celular. Se você limpar os dados do navegador ou desinstalar o app, é só baixar de novo — as músicas continuam na nuvem.
- No iPhone, abra o app pelo ícone da Tela de Início (e não pelo Safari) para os downloads ficarem guardados com o app.
