# Assets binários

Os 55 arquivos binários do projeto (ícones, fontes, fixtures de teste e o gradle-wrapper.jar)
estão aqui em base64 porque a integração de upload só aceita texto.

Para restaurar na raiz do repositório:

```sh
cat assets-binarios/parte-*.b64 | base64 -d | tar -xz
```
