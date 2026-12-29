---
layout: default
permalink: /pt-br/comparison/
lang: pt-BR
comparison: true
title: Audio Blackbox e Reverb
description: Comparação com fontes de dois gravadores retroativos para Android, incluindo armazenamento, recuperação após reinício e formatos de exportação.
---

# Audio Blackbox e Reverb

Os dois apps Android guardam áudio recente para você salvar algo depois que aconteceu. A principal diferença é onde esse histórico fica. A comparação usa a documentação publicada de cada projeto; os recursos podem mudar.

| Pergunta | Audio Blackbox | Reverb |
| --- | --- | --- |
| Onde fica o áudio recente? | Em um buffer circular na RAM, fora do armazenamento até Salvar ou Ao vivo. | No armazenamento do aparelho. |
| O que acontece após reiniciar o app? | O buffer não salvo na RAM se perde. | O histórico no armazenamento do aparelho volta após reiniciar. |
| Como se ajusta a retenção? | De cinco em cinco minutos, até o limite seguro de memória para o aparelho e a qualidade. | Limites por tempo ou tamanho. |
| Em quais formatos salva? | AAC ou Opus. | WAV ou FLAC para PCM de 16 bits compatível. |
| Anúncios e código-fonte? | Sem anúncios; código sob GPL-3.0. | Sem anúncios; código sob GPL-3.0. |

## Fontes

- O [núcleo de captura e memória do Audio Blackbox](https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/features/01-capture-and-memory-core.md) documenta o buffer em RAM e sua volatilidade. A [listagem no Google Play](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) documenta o limite seguro de retenção, AAC e Opus, ausência de anúncios e código sob GPL-3.0.
- A [página do Reverb no F-Droid](https://f-droid.org/en/packages/app.smallthingz.reverb/), versão 0.1.3, consultada em 29/12/2026, documenta armazenamento no aparelho, recuperação após reinício, retenção por tempo ou tamanho, WAV e FLAC para PCM de 16 bits compatível, ausência de anúncios e código sob GPL-3.0. O [repositório do projeto](https://github.com/SmallThingz/reverb) também descreve o buffer em armazenamento.

## Quando escolher o Audio Blackbox

Escolha se você prefere manter o áudio recente em memória volátil até salvar ou iniciar Ao vivo, e AAC ou Opus atende ao seu uso. A janela na RAM depende do aparelho e da qualidade. O áudio não salvo não resiste a uma reinicialização.

<p><a class="comparison-play" href="https://play.google.com/store/apps/details?id=cc.machado.audioblackbox" target="_blank" rel="noopener noreferrer">Instalar pelo Google Play</a></p>

## Quando escolher o Reverb

Escolha se recuperar o histórico recente após reiniciar o app é prioridade, ou se você precisa selecionar um trecho pela forma de onda e exportar WAV ou FLAC a partir de PCM de 16 bits compatível. O Reverb também permite ouvir a seleção e cortar uma gravação salva.
