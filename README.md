<p align="center">
  <img src="android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Super NESDroid XMB" width="160" />
</p>

<h1 align="center">Super NESDroid XMB</h1>

<p align="center">
  Emulador de Super Nintendo (SNES) para Android baseado no núcleo <strong>Snes9x (libretro)</strong> com interface <strong>PS3 XMB</strong>, Loja integrada, RetroAchievements, filtros xBRZ, Cheats e controles virtuais em SVG.
</p>

---

## Principais Recursos

- **Interface PS3 XMB (`XmbUi.kt`):**
  - Navegação fluida por toque, D-Pad ou gamepad físico, com ondas animadas e efeitos sonoros.
  - 4 abas principais: **Jogos**, **Loja**, **Conquistas** e **Ajustes**.
- **Loja Integrada (Minerva Archive + `libtorrent4j`):**
  - Catálogo pré-embutido de jogos SNES pronto para uso imediato e busca rápida.
  - Atualização incremental ao deslizar para baixo no topo da lista (*pull-to-refresh*).
  - Download via torrent com barra de progresso, velocidade e seeds em tempo real, extração automática de `.zip` para `.sfc` e remoção do `.zip` após concluir.
- **Biblioteca de Jogos & Capas:**
  - Capas oficiais (*boxarts* SNES via `libretro-thumbnails`) com proporção uniforme (`1.35:1`) e cache local.
  - Pressione e segure sobre qualquer jogo na aba **Jogos** para apagá-lo da lista e do armazenamento do aparelho.
- **RetroAchievements:**
  - Login direto na aba **Conquistas**, progresso de toda a biblioteca e visualização detalhada com miniaturas (*badges*) na XMB e no menu in-game.
- **Controles Virtuais em SVG & Editor In-Game:**
  - Botões vetoriais (`VectorDrawable`) com D-Pad 8 direções, inclinação física e rolagem de polegar no ABXY (`Y+B` / `A+B`).
  - Editor de controles com **grade (snap-to-grid)**, **controle de opacidade (`20%`–`100%`)** e **tamanho individual por botão (`50%`–`160%`)**.
- **Menu In-Game (Botão Voltar):**
  - **Cheats** com banco embutido (`data/cheats.bml`) + adição manual de códigos (Game Genie, PAR, `addr/val`).
  - **Salvar / Carregar Estado** unificado em **5 slots** com data e hora.
  - **Ver Conquistas** com miniaturas e progresso.
  - **Editar Controles**, **Reiniciar Console** e **Voltar para XMB**.
- **Filtros de Vídeo:**
  - Escalonamento nativo **xBRZ** em C++ (`Desativado`, `2xBRZ`, `3xBRZ`, `4xBRZ`), proporção **4:3 / Tela Cheia** e contador de FPS.

---

## Compilação Android

### Requisitos
- JDK 17+
- Android SDK (`compileSdk 35`, `minSdk 24`), NDK `27.3.13750724` e CMake `3.22.1`
- Gradle `8.7`

### Comando de Build
```bash
cd android
gradle assembleDebug assembleRelease
```

Os APKs gerados ficam em:
- `android/app/build/outputs/apk/debug/app-debug.apk`
- `android/app/build/outputs/apk/release/app-release-unsigned.apk`

---

## GitHub Actions (Build & Auto Release)

O workflow [.github/workflows/android-release.yml](.github/workflows/android-release.yml) compila automaticamente os APKs (`Debug` e `Release`) a cada push em `main`/`master` ou tag `v*` e publica uma **GitHub Release** com os APKs anexados.
