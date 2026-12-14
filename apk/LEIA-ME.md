# APK FilmCraft Android 0.1.5

- Arquivo: `filmcraft-0.1.5-pacotes-1-2-3-4-5-6-7-8-9-10-11-12-13-arm64-v8a.apk`
- Tamanho: 33.602.059 bytes
- SHA-256: `b5ddb22a0a36c4904c29a5bb6a8279bcc79dec564d91ea3037efee3c56bf83f8`
- Arquitetura: arm64-v8a · minSdk 29 (Android 10) · targetSdk 36 · assinado debug

O APK está dividido em partes base64 porque a integração de upload só aceita texto.
Para remontar:

```sh
cat apk/filmcraft-0.1.5.apk.parte-*.b64 | base64 -d > filmcraft-0.1.5.apk
sha256sum filmcraft-0.1.5.apk
```
