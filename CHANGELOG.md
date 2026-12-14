# Changelog — FilmCraft Android

Editor de vídeo profissional para Android, baseado no port bearcraft-studios/filmcraft-android
(motor Rust do FilmCraft original, storytold) com a camada profissional implementada pacote a pacote.
Todas as entregas são arm64-v8a, minSdk 29, targetSdk 36, assinadas debug.

## 0.1.5 — Pacote 13: Canvas Android (2026-12-11)
- Barra do canvas no espaço acima do preview: **Program | Source** à esquerda, **Vista | Clipe** + engrenagem à direita; timeline e barra inferior intactas.
- Source sem dividir a tela: mesmo preview mostra o clipe bruto, com nome e In/Out, som próprio, Mark In/Out, Insert (empurra) e Overwrite (cobre), usando os comandos `source.*` do monitor original.
- Transporte cresce para o lado ao deslizar: timecode, edit point anterior/próximo, frame anterior/próximo, Play, Mark In/Out, Loop do trecho, Export Frame PNG via SAF, Undo/Redo.
- Engrenagem abre folha inferior: Safe Margins, réguas/guias, Transparency Grid com xadrez alfa real, qualidade Full/1/2/1/4, Fit view.
- Pinça sem conflito: Vista = zoom/pan da vista; Clipe = mover/escalar/rotacionar como antes.
- Toque longo no preview = tela cheia limpa; toque = play/pause.
- Performance: durante o gesto o preview renderiza proxy de no máximo 540p e volta à resolução cheia ao soltar; commits de transform limitados a ~60 Hz com flush final.
- Testes: 16/16 pacotes; Gradle assembleRelease OK. SHA-256 do APK: `b5ddb22a0a36c4904c29a5bb6a8279bcc79dec564d91ea3037efee3c56bf83f8`.

## 0.1.4 — Correção de crash nas abas de Export settings (2026-12-11)
- Interchange/Render/Import fechavam o app: cada aba tinha `verticalScroll` aninhado dentro do painel já rolável e o Compose media altura infinita. Removida a rolagem interna das abas; conteúdo inalterado.

## 0.1.3 — Formato dentro de Export settings (2026-12-11)
- Painel Formats removido da edição. A escolha de formato (H.264, ProRes, ProRes MXF, DNxHR HQ, PNG, GIF, WAV) vive dentro de **Export settings**, junto de resolução e fps; **Export video** exporta exatamente formato/resolução/fps escolhidos.
- Interchange/Render/Import viraram abas dentro de Export settings. EDL fora por decisão.
- DNxHR HQ julgado pela resolução/fps escolhidos: acima de 1080p, 30fps ou 1m05s fica indisponível com o motivo, Export video desabilitado e a ponte recusa. Sem downscale/trim silencioso.

## 0.1.2 — DNxHR HQ com limites (2026-12-11)
- Preset DNxHR HQ (MXF OP1a + PCM, fundo com progresso/cancelar, SAF) com limites duros: máximo 1920×1080, 30fps e 65 segundos; acima disso indisponível com motivo na tela e recusa na ponte.

## 0.1.1 — Pacote 7: Formatos/interchange (2026-12-11)
- Exportação em fundo com progresso e cancelar, fila de jobs, salvando via SAF: H.264 MP4, ProRes 422 HQ, ProRes MXF OP1a, sequência PNG (zip), GIF animado, WAV.
- Interchange: exporta/importa FCP7 XML, FCPXML, OTIO, AAF, OMF via SAF; arquivo inválido dá erro claro e não toca o projeto.
- Render previews em fundo, apagar render files, barra verde/amarela/vermelha no topo da régua.
- Importação ampla (MXF, MPEG-TS, Matroska/WebM VP8/VP9, AV1, ProRes, H.264/HEVC, APV) e sequência de imagens numerada via pasta SAF.
- HEVC/AV1 export não oferecidos: o motor não tem encoder embutido.

## 0.1.0 — Pacote 8: Ambiente/agentes (2026-12-11)
- 9 workspaces do original (Editing, Assembly, Color, Effects, Audio, Captions & Graphics, Learning, Review, All Panels) com foco de painel + ordem da barra; workspace personalizado e Reset.
- Editor de atalhos de teclado físico com busca, remapeamento por tecla, conflito reportado e restaurar padrões; atalhos funcionam no app sem roubar digitação.
- Canal de agentes JSON só loopback 127.0.0.1, desligado por padrão, com token; métodos list/execute/state; console manual de comandos.
- Stock & Templates: templates gráficos do motor, atalhos de música/TTS. MCP stdio e catálogo de stock music sem entrega (bloqueios Android/serviço).

## 0.0.9 — Pacote 10: Arquivo/projeto/mídia (2026-12-10)
- Painel Project com bins em árvore, busca, ordenação, grade/lista com miniaturas, importar direto no bin via SAF, inserir na timeline, mover entre bins, apagar vira offline.
- Proxies H.264 ¼ e ProRes ¼, anexar/desanexar via SAF, ligar/desligar proxies.
- Relink individual e em lote, Make offline.
- Renomear projeto, Save a copy e Collect files (zip) via SAF.
- Media Browser por pasta SAF com permissão persistida, sem permissão ampla.

## 0.0.8 — Polimento visual da timeline (2026-12-10)
- Cabeçalho de trilha em grade de 2 linhas sem truncar nome; timeline preenche a área com lanes fantasma e grade de tempo; botão + na barra; waveform espelhada e normalizada ocupando o clipe; barra fina integrada; régua com fundo de painel; preview sem moldura.

## 0.0.7 — Pacote 12: Timeline livre profissional (2026-12-10)
- Todas as trilhas como linhas (V3/V2/V1, A1/A2…, Mix por último), cabeçalho com renomear/adicionar/apagar trilha, altura, lock, olho, M/S.
- Arrastar clipe direto com o dedo entre trilhas do mesmo tipo e para os lados, ghost, snap magnético com linha amarela, som vinculado acompanha; chip Overwrite/Insert.
- Altura de trilha arrastando o divisor, salva no projeto. Régua com timecode, marcadores coloridos, playhead livre, rolagem livre e follow por página.
- Clipe com faixa de nome + selo fx, filmstrip, waveform, transições visíveis, linha de volume/opacidade arrastável. Multi-seleção por toque.
- Comandos de mouse do PC adaptados ao toque: pinça = zoom, arrastar = um dedo, clique = toque, clique direito = toque longo.

## 0.0.6 — Pacote 6: Áudio profissional (2026-12-10)
- Mixer com strips A1…/S1…/Mix, fader −60..+15 dB, pan, mute, solo, saída, submixes.
- Inserts: biblioteca completa de 55 efeitos de áudio com busca e parâmetros; sends com nível, pré/pós-fader, mute.
- Automação Off/Read/Latch/Touch/Write, keyframes de fader/pan e Record pass durante a reprodução.
- Clip mixer, efeitos no clipe com keyframes, Essential Sound (Dialogue/Music/SFX/Ambience, auto-match, ducking).
- Loudness BS.1770-4/EBU R128: LUFS integrado, true peak, LRA e nível ao vivo.

## 0.0.5 — Pacote 11: Script/transcrição (2026-12-10)
- Transcript sobre o Whisper existente: palavras com tempo/falante, seleção por toque, busca, corrigir palavra, Extract/Lift por texto, remover fillers/pausas, gerar legendas, exportar .txt/.srt via SAF, renomear falante.
- Script: criar com texto importado, editar linhas, slate, takes vinculados à mídia, marcas de diálogo, cues.
- Os 30 comandos `script.*` que não existiam no motor foram portados do original.

## 0.0.4 — Zoom nos scopes e importação de LUT (2026-12-10)
- Scopes com zoom por pinça 1x–8x, pan, botões −/+, porcentagem e reset.
- Importar LUT `.cube` via SAF nos slots Input e Look; a LUT fica embutida no arquivo do projeto.

## 0.0.3 — Pacote 4: Cor (2026-12-10)
- Lumetri completo: Basic Correction, Creative, Curves (luma/R/G/B e hue vs sat/hue/luma, luma vs sat, sat vs sat) com editor por toque, Color Wheels, HSL Secondary, Vignette.
- Seções ligáveis/resetáveis, keyframes nos parâmetros animáveis.
- Scopes do frame com grade: waveform RGB, parade, histograma, vectorscope.

## Pacotes 1, 2, 3, 5 e 9 (2026-12-10, antes da numeração 0.0.3)
- **Pacote 1 — Edição/timeline:** ripple in/out, roll, slip, slide, rate stretch, copiar/colar/paste-insert, ripple delete, fechar gaps, insert/overwrite de três pontos, seleção vinculada, sync lock; painel de marcadores completo; histórico com undo/redo nomeados.
- **Pacote 2 — Áudio simples:** ganho −24..+24 dB, normalizar clipe/mix, pico do clipe, crossfade constant-power, mute/solo de trilha, medidor de nível ao vivo.
- **Pacote 3 — Arquivos de legenda:** importar/exportar .srt/.vtt/.scc via SAF (geração Whisper, edição e burn-in já existiam).
- **Pacote 5 — Efeitos e keyframes:** biblioteca de 115 efeitos de vídeo por categoria com busca, parâmetros editáveis, keyframes com interpolação e gráfico, 27 blend modes, Motion/Opacity completos, máscaras por efeito (elipse, retângulo, polígono, caminho livre por toques).
- **Pacote 9 — Texto e gráficos:** clipes gráficos e camadas, Type horizontal/vertical com fontes do aparelho, parágrafo, tracking/leading, fill sólido/gradiente, strokes, fundo, sombra; Shape (retângulo, elipse, polígono); Pen por toques; transform com keyframes; templates gráficos do motor.

## Pendências conhecidas
- Motor ainda no snapshot v0.13.0 do port; remnants por pacote (trim monitor, multicam, presets de efeito, edição de vértices de máscara/Pen, seletor de cor livre no Graphics, .fcgt, fluxo HDR dedicado, radar de loudness contínuo, dock livre, MCP stdio, catálogo stock, encoder HEVC/AV1, textura GPU/SurfaceView).
- EDL fora por decisão. DNxHR HQ limitado a 1080p/30fps/65s.
