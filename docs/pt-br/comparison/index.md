---
layout: default
permalink: /pt-br/comparison/
lang: pt-BR
comparison: true
title: Audio Blackbox e Reverb
description: Comparação com fontes de dois gravadores retroativos para Android, incluindo armazenamento, recuperação após reinício e formatos de exportação.
---

# Audio Blackbox e Reverb

Os dois apps Android guardam áudio recente para você salvar algo depois que aconteceu. A principal diferença é onde esse histórico fica. A comparação usa o Reverb versão 0.1.3 no [F-Droid](https://f-droid.org/en/packages/app.smallthingz.reverb/), consultado em 29/12/2026, e a [documentação atual do Audio Blackbox](https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/features/01-capture-and-memory-core.md). Os recursos podem mudar depois dessa data.

| Pergunta | Audio Blackbox | Reverb 0.1.3 |
| --- | --- | --- |
| Onde fica o áudio recente? | Em um buffer circular na RAM, sem gravar o histórico no armazenamento até tocar em Salvar ou iniciar Ao vivo. [Núcleo de captura e memória](https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/features/01-capture-and-memory-core.md) | No armazenamento do aparelho. [F-Droid, v0.1.3, consultado em 29/12/2026](https://f-droid.org/en/packages/app.smallthingz.reverb/) |
| O que acontece após reiniciar o app? | O buffer não salvo na RAM se perde. [Núcleo de captura e memória](https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/features/01-capture-and-memory-core.md) | O histórico em disco volta após reiniciar o app. [F-Droid, v0.1.3, consultado em 29/12/2026](https://f-droid.org/en/packages/app.smallthingz.reverb/) |
| Como se ajusta a retenção? | Começa em cinco minutos, aumenta de cinco em cinco e para no limite seguro de memória para a qualidade e o aparelho escolhidos. Não é ilimitada. [Audio Blackbox no Google Play](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) | Limites configuráveis por tempo ou tamanho. [F-Droid, v0.1.3, consultado em 29/12/2026](https://f-droid.org/en/packages/app.smallthingz.reverb/) |
| Em quais formatos salva? | AAC ou Opus. [Audio Blackbox no Google Play](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) | WAV ou FLAC quando a origem for PCM de 16 bits compatível. [F-Droid, v0.1.3, consultado em 29/12/2026](https://f-droid.org/en/packages/app.smallthingz.reverb/) |
| Anúncios e código-fonte? | Sem anúncios; código publicado sob GPL-3.0. [Audio Blackbox no Google Play](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) | Sem anúncios; código publicado sob GPL-3.0. [F-Droid, v0.1.3, consultado em 29/12/2026](https://f-droid.org/en/packages/app.smallthingz.reverb/) |

## Quando escolher o Audio Blackbox

Escolha se você prefere manter o áudio recente em memória volátil até salvar ou iniciar Ao vivo, e AAC ou Opus atende ao seu uso. A janela na RAM depende do aparelho e da qualidade. O áudio não salvo não resiste a uma reinicialização. [Veja como o buffer funciona](https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/features/01-capture-and-memory-core.md).

## Quando escolher o Reverb

Escolha se recuperar o histórico recente após reiniciar o app é prioridade, ou se você precisa selecionar um trecho pela forma de onda e exportar WAV ou FLAC a partir de PCM de 16 bits compatível. O Reverb também permite ouvir a seleção e cortar uma gravação salva. [F-Droid, Reverb v0.1.3, consultado em 29/12/2026](https://f-droid.org/en/packages/app.smallthingz.reverb/).
