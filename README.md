# my-wisp

Ditado por voz no Android usando os modelos locais do PC. Um botão flutuante grava a fala no
celular, envia o áudio para este computador pelo Tailscale, o VoxType transcreve e o texto é
escrito no campo em foco.

```
celular (botão flutuante) ──WAV──▶ tailscale serve (HTTPS) ──▶ server/mywisp_server.py ──▶ voxtype transcribe
        ◀──────────────────────────── texto ────────────────────────────────────────────┘
```

## Uso

- **Toque** no botão: começa a gravar. `✓` envia, `✕` descarta.
- **Segure** o botão: grava enquanto estiver pressionado e envia ao soltar.
- **Arraste** o botão para reposicioná-lo; ele gruda na borda mais próxima.

O botão aparece quando o teclado abre. As configurações (endereço do servidor, token, "mostrar
sempre") ficam no app **my-wisp** da lista de apps.

## Servidor (`server/`)

`mywisp_server.py` usa só a biblioteca padrão do Python e chama `voxtype transcribe`, então o
motor e o modelo são os que estiverem configurados no VoxType.

```sh
./server/install.sh    # serviço systemd de usuário + `tailscale serve` na porta 8477 (só tailnet)
                       # na primeira vez gera um token e mostra endereço e token para pôr no app
journalctl --user -u mywisp-server -f
```

| Rota | Descrição |
| --- | --- |
| `GET /health` | `{"ok": true, "voxtype": "..."}` |
| `POST /transcribe` | corpo = áudio WAV (16 kHz mono; outras taxas são convertidas pelo ffmpeg) → `{"text": "..."}` |

As duas rotas exigem `Authorization: Bearer <token>`. O servidor não sobe sem `MYWISP_TOKEN`; para
rodar sem token, de propósito, defina `MYWISP_ALLOW_NO_TOKEN=1`.

Opções ficam em `~/.config/mywisp/server.env`, uma `VAR=valor` por linha: `MYWISP_TOKEN`,
`MYWISP_ENGINE`, `MYWISP_PORT`, `MYWISP_MAX_MB`. O texto ditado nunca é gravado em log.

## App Android (`android/`)

Kotlin sem dependências, Android 11+. O build precisa do SDK do Android (`ANDROID_HOME` ou
`sdk.dir` em `android/local.properties`).

O endereço do servidor é informado no próprio app. Para já sair preenchido na instalação, coloque
o seu em `android/local.properties`, que fica fora do git:

```properties
mywisp.serverUrl=https://meu-pc.minha-tailnet.ts.net:8477
```

```sh
./android/install.sh [serial-adb]    # compila, instala, concede o microfone e ativa o serviço
cd android && ./gradlew :app:testDebugUnitTest
```

O app é um serviço de acessibilidade porque é isso que permite desenhar sobre o teclado, usar o
microfone com outro app na tela e digitar no campo em foco. O texto entra como se viesse de um
teclado (Android 13+); se o campo não aceitar, o app reescreve o campo, cola, ou deixa o texto na
área de transferência.

Onde olhar:

- `DictationService.kt`: o fluxo do ditado (toque, segurar, enviar).
- `BubbleOverlay.kt`: o botão flutuante e os gestos.
- `TextInserter.kt`: como o texto chega ao campo.
- `adb logcat -s mywisp`: duração, pico do microfone e resultado de cada ditado.

## Licença

[MIT](LICENSE)
