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

## 5. App Android nativo (funciona no Android Auto)

Além do app instalado pelo navegador, existe um app Android de verdade (arquivo APK), que aparece no Android Auto do carro.

### Instalar no celular
1. No celular Android, abra https://healthphysiogroup.github.io/vitrola/vitrola.apk (ou, no app da Vitrola, ícone de pessoa → **Baixar app Android**).
2. Abra o arquivo baixado. O Android vai pedir para **permitir instalar apps desta fonte** (Chrome ou Arquivos): permita e toque em **Instalar**.
   Se aparecer um aviso do Play Protect, toque em **Mais detalhes → Instalar mesmo assim**.
3. Abra a Vitrola e entre com o mesmo e-mail e senha.
4. Baixe as músicas que quer ouvir sem internet (ícone ⬇, **Baixar** numa lista, ou menu ⋮ → **Baixar músicas novas sozinho**).

Os downloads do app nativo são separados dos downloads do app do navegador.

### Liberar no Android Auto (uma vez só)
Apps instalados fora da Play Store ficam escondidos no carro até você liberar:
1. No celular, abra as configurações do **Android Auto** (Configurações → Dispositivos conectados → Android Auto, ou pelo app Android Auto).
2. Role até o fim e toque **10 vezes** em **Versão** até aparecer a mensagem de desenvolvedor. Confirme.
3. Toque nos **três pontinhos** no canto de cima → **Configurações do desenvolvedor**.
4. Marque **Fontes desconhecidas** (Unknown sources).
5. Volte às configurações do Android Auto → **Personalizar inicializador** (Customize launcher) e confira se a **Vitrola** está marcada.
6. Conecte no carro: a Vitrola aparece entre os apps de música, com as abas Músicas, Curtidas, Baixadas e Playlists.

No carro, sem internet, aparecem só as músicas baixadas.

### Atualizações do app Android
A partir da versão 1.2, o app avisa quando há versão nova (faixa "Nova versão disponível" no topo) e instala sozinho ao tocar em **Atualizar**.
Na primeira vez, o Android pede para permitir que a Vitrola instale atualizações ("Permitir desta fonte"). Depois disso, basta tocar em Atualizar.
Também dá para procurar manualmente no menu ⋮ → **Procurar atualização**.

Para publicar uma versão nova: aumente `versionCode`/`versionName` em `android/app/build.gradle.kts`, gere o APK assinado com a mesma chave, troque `vitrola.apk` e atualize `app-version.json`.

## Organizar nomes das músicas

No site, toque no ícone de pessoa (Conta e downloads) → **Organizar nomes das músicas**. O app propõe tirar número da faixa, sites e nomes de quem postou, e separa "Artista - Música". Você revisa, corrige o que quiser e salva. Músicas enviadas daqui em diante já entram arrumadas. O app Android pega os nomes novos na próxima atualização da lista.
