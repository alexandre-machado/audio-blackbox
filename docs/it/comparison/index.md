---
layout: default
permalink: /it/comparison/
lang: it
comparison: true
title: Registratori retroattivi per Android
description: Confronta sette registratori retroattivi per Android per archiviazione, durata, formati, costi e installazione, con fonti ufficiali.
---

# Registratori retroattivi per Android

Queste sette app permettono di salvare l'audio recente dopo che è accaduto. Le informazioni provengono dalle fonti pubblicate da ogni progetto, consultate il 29/12/2026. “Non indicato” significa che tali fonti non stabiliscono la risposta. Questa pagina è pubblicata dal creatore di Audio Blackbox.

## In breve

| App | Audio recente | Durata della cronologia | File salvati |
| --- | --- | --- | --- |
| [Audio Blackbox](#audio-blackbox) | RAM fino al salvataggio | Passi di cinque minuti; limite del dispositivo e della qualità | AAC (.aac) o Opus (.ogg) |
| [Reverb](#reverb) | Archiviazione del dispositivo | Limite di tempo o dimensione | WAV; FLAC per PCM compatibile a 16 bit |
| [Echo](#echo) | RAM | 1, 5 o 30 min; 2 o 6 h; tutto il buffer nella RAM; limite di RAM regolabile | Opus (.ogg) o WAV (.wav) |
| [Gecko](#gecko) | RAM | 1, 5 o 30 min; 2 o 6 h; durata personalizzata o tutto il buffer | WAV |
| [good-echo](#good-echo) | Audio compresso nella RAM | Impostazione RAM; durata esatta non indicata | Opus (.opus) |
| [Alibi](#alibi) | Archiviazione del dispositivo | Regolabile da 1 min a 23 h 59 min | AAC (.aac) predefinito da Android 8; video MP4 da Android 10, 3GP prima |
| [Life Recorder](#life-recorder) | Archiviazione privata dell'app sul telefono | Fino a 60 min; durata personalizzata al salvataggio | Non indicato |

## Dettagli delle app

I campi seguono lo stesso ordine per tutte le app. La durata è un'opzione pubblicata di salvataggio o un'impostazione del buffer; non garantisce che ogni dispositivo conservi quella quantità di audio.

<section class="comparison-app" id="audio-blackbox">
<h3>Audio Blackbox</h3>
<p>Per chi vuole tenere l'audio recente nella memoria volatile fino a quando decide di salvarlo, con output AAC o Opus e la possibilità di continuare a registrare da quel momento.</p>
<dl>
<div><dt>Audio recente</dt><dd>Buffer circolare nella RAM; l'audio non salvato va perso se l'app si riavvia. Salva e Live scrivono nell'archiviazione del telefono.</dd></div>
<div><dt>Durata della cronologia</dt><dd>Parte da cinque minuti e si regola a passi di cinque minuti fino al limite sicuro della RAM del dispositivo e della qualità.</dd></div>
<div><dt>File salvati</dt><dd>AAC (.aac) o Opus (.ogg), quando è disponibile un codificatore Opus.</dd></div>
<div><dt>Pubblicità</dt><dd>Nessuna pubblicità.</dd></div>
<div><dt>Licenza</dt><dd>GPL-3.0.</dd></div>
<div><dt>Prezzo e acquisti</dt><dd>Installazione e uso gratuiti; Live è limitato a 2 ore, a meno che si acquisti lo sblocco Pro facoltativo con pagamento unico.</dd></div>
<div><dt>Android minimo</dt><dd>Android 10.</dd></div>
<div><dt>Installazione</dt><dd><a href="https://play.google.com/store/apps/details?id=cc.machado.audioblackbox">Google Play</a>.</dd></div>
<div><dt>Versione e data</dt><dd>2222; inviata a Google Play il 26/12/2026.</dd></div>
</dl>
<p><a class="comparison-play" href="https://play.google.com/store/apps/details?id=cc.machado.audioblackbox">Scarica Audio Blackbox da Google Play</a></p>
</section>

<section class="comparison-app" id="reverb">
<h3>Reverb</h3>
<p>Per chi vuole una cronologia nell'archiviazione del dispositivo che torna dopo il riavvio dell'app, con selezione tramite forma d'onda ed esportazione WAV o FLAC compatibile.</p>
<dl>
<div><dt>Audio recente</dt><dd>Buffer nell'archiviazione del dispositivo; la cronologia viene ripristinata dopo il riavvio dell'app.</dd></div>
<div><dt>Durata della cronologia</dt><dd>Conservazione configurabile per tempo o dimensione; non è indicato un massimo fisso.</dd></div>
<div><dt>File salvati</dt><dd>WAV; FLAC per PCM compatibile a 16 bit.</dd></div>
<div><dt>Pubblicità</dt><dd>Nessuna pubblicità.</dd></div>
<div><dt>Licenza</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Prezzo e acquisti</dt><dd>Download gratuito su F-Droid; acquisti non indicati.</dd></div>
<div><dt>Android minimo</dt><dd>Android 9.</dd></div>
<div><dt>Installazione</dt><dd><a href="https://f-droid.org/en/packages/app.smallthingz.reverb/">F-Droid</a> o <a href="https://github.com/SmallThingz/reverb/releases/tag/v0.1.3">GitHub Releases</a>.</dd></div>
<div><dt>Versione e data</dt><dd>0.1.3; aggiunta a F-Droid il 04/12/2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="echo">
<h3>Echo</h3>
<p>Per chi vuole un buffer nella RAM gratuito e open source, con durate preimpostate per salvare file Opus o WAV.</p>
<dl>
<div><dt>Audio recente</dt><dd>Buffer circolare nella RAM.</dd></div>
<div><dt>Durata della cronologia</dt><dd>Salva gli ultimi 1, 5 o 30 minuti, 2 o 6 ore, oppure tutto l'audio nella RAM; il limite di RAM è regolabile.</dd></div>
<div><dt>File salvati</dt><dd>Opus (.ogg) o WAV (.wav) non compresso.</dd></div>
<div><dt>Pubblicità</dt><dd>Non indicato.</dd></div>
<div><dt>Licenza</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Prezzo e acquisti</dt><dd>Gratuita secondo il repository; acquisti non indicati.</dd></div>
<div><dt>Android minimo</dt><dd>Android 11 per la versione 2.1.0.</dd></div>
<div><dt>Installazione</dt><dd><a href="https://f-droid.org/en/packages/eu.mrogalski.saidit/">F-Droid</a>.</dd></div>
<div><dt>Versione e data</dt><dd>2.1.0; aggiunta a F-Droid il 02/12/2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="gecko">
<h3>Gecko</h3>
<p>Per chi vuole un buffer nella RAM con durate preimpostate o personalizzate e l'opzione di continuare a registrare.</p>
<dl>
<div><dt>Audio recente</dt><dd>Buffer circolare nella RAM.</dd></div>
<div><dt>Durata della cronologia</dt><dd>Salva gli ultimi 1, 5 o 30 minuti, 2 o 6 ore, un periodo personalizzato o tutto il buffer; la quantità di RAM e la frequenza di campionamento sono regolabili.</dd></div>
<div><dt>File salvati</dt><dd>WAV.</dd></div>
<div><dt>Pubblicità</dt><dd>Nessuna pubblicità.</dd></div>
<div><dt>Licenza</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Prezzo e acquisti</dt><dd>Download gratuito su F-Droid; acquisti non indicati.</dd></div>
<div><dt>Android minimo</dt><dd>Android 10.</dd></div>
<div><dt>Installazione</dt><dd><a href="https://f-droid.org/en/packages/com.anant.gecko/">F-Droid</a> o <a href="https://github.com/anantdark/Gecko/releases">GitHub Releases</a>.</dd></div>
<div><dt>Versione e data</dt><dd>1.0.5 su F-Droid, aggiunta il 20/11/2026; 1.0.7 su GitHub Releases, pubblicata il 08/11/2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="good-echo">
<h3>good-echo</h3>
<p>Per chi vuole una derivazione gratuita di Echo che conserva audio Opus compresso in un buffer RAM configurabile.</p>
<dl>
<div><dt>Audio recente</dt><dd>Frame Opus compressi nella RAM.</dd></div>
<div><dt>Durata della cronologia</dt><dd>Regolabile in base alla quantità di RAM; durata esatta non indicata.</dd></div>
<div><dt>File salvati</dt><dd>Opus in un contenitore Ogg (.opus).</dd></div>
<div><dt>Pubblicità</dt><dd>Nessuna pubblicità.</dd></div>
<div><dt>Licenza</dt><dd>GPL-3.0-or-later.</dd></div>
<div><dt>Prezzo e acquisti</dt><dd>Gratuita; il progetto afferma di aver rimosso gli acquisti Google Play.</dd></div>
<div><dt>Android minimo</dt><dd>Android 11.</dd></div>
<div><dt>Installazione</dt><dd><a href="https://f-droid.org/en/packages/com.goodecho.app/">F-Droid</a>.</dd></div>
<div><dt>Versione e data</dt><dd>2.0.0; aggiunta a F-Droid il 10/07/2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="alibi">
<h3>Alibi</h3>
<p>Per chi vuole salvare audio recente o video con audio facoltativo, anche per usare il telefono come dashcam.</p>
<dl>
<div><dt>Audio recente</dt><dd>I blocchi di registrazione finiscono per impostazione predefinita nell'archiviazione privata e crittografata dell'app; si può scegliere un'altra cartella.</dd></div>
<div><dt>Durata della cronologia</dt><dd>Durata configurabile da 1 minuto a 23 ore e 59 minuti; l'esempio pubblicato di 30 minuti è una possibile impostazione.</dd></div>
<div><dt>File salvati</dt><dd>Audio AAC (.aac) predefinito da Android 8; si possono scegliere altri formati audio. Video MP4 da Android 10 o 3GP nelle versioni precedenti.</dd></div>
<div><dt>Pubblicità</dt><dd>Su Google Play non compare l'etichetta “Contiene annunci”.</dd></div>
<div><dt>Licenza</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Prezzo e acquisti</dt><dd>Download gratuito su Google Play; acquisti non indicati.</dd></div>
<div><dt>Android minimo</dt><dd>Android 7.</dd></div>
<div><dt>Installazione</dt><dd><a href="https://f-droid.org/en/packages/app.myzel394.alibi/">F-Droid</a>, <a href="https://play.google.com/store/apps/details?id=app.myzel394.alibi">Google Play</a> o <a href="https://github.com/Myzel394/Alibi/releases">GitHub Releases</a>.</dd></div>
<div><dt>Versione e data</dt><dd>0.5.3; aggiunta a F-Droid il 16/09/2024.</dd></div>
</dl>
</section>

<section class="comparison-app" id="life-recorder">
<h3>Life Recorder</h3>
<p>Per chi vuole un buffer circolare di un'ora su Android o iPhone, con trascrizione facoltativa sul dispositivo tramite PRO.</p>
<dl>
<div><dt>Audio recente</dt><dd>Archiviazione privata dell'app sul telefono.</dd></div>
<div><dt>Durata della cronologia</dt><dd>Buffer circolare di 60 minuti; salva gli ultimi 5, 10 o un numero personalizzato di minuti fino a un'ora.</dd></div>
<div><dt>File salvati</dt><dd>Non indicato.</dd></div>
<div><dt>Pubblicità</dt><dd>Su Google Play non compare l'etichetta “Contiene annunci”.</dd></div>
<div><dt>Licenza</dt><dd>Proprietaria; uso personale e non commerciale secondo i <a href="https://liferecorderapp.com/terms.html">termini dell'autore</a>.</dd></div>
<div><dt>Prezzo e acquisti</dt><dd>Ascolto, salvataggio, taglio e condivisione gratuiti; abbonamento PRO a 2,49 USD/mese o 14,99 USD/anno, con prezzi diversi secondo il Paese.</dd></div>
<div><dt>Android minimo</dt><dd>Android 8.0.</dd></div>
<div><dt>Installazione</dt><dd><a href="https://play.google.com/store/apps/details?id=com.record.liferecorder">Google Play</a>; disponibile anche per iPhone dal <a href="https://liferecorderapp.com/">sito dell'autore</a>.</dd></div>
<div><dt>Versione e data</dt><dd>2.1.21; scheda Google Play aggiornata il 22/12/2026.</dd></div>
</dl>
</section>

## Fonti

Pagine ufficiali consultate il 29/12/2026. Le date delle versioni seguenti sono quelle pubblicate dalle fonti.

- **Audio Blackbox 2222:** [esecuzione di rilascio](https://github.com/alexandre-machado/audio-blackbox/actions/runs/51996817523), inviata a Google Play il 26/12/2026, per versione e data; [scheda Google Play](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) per buffer RAM, durata, formati, pubblicità, licenza, limite gratuito di Live e acquisti; [impostazioni Android](https://github.com/alexandre-machado/audio-blackbox/blob/main/app/build.gradle.kts) per SDK minimo.
- **Reverb 0.1.3:** [scheda F-Droid](https://f-droid.org/en/packages/app.smallthingz.reverb/), aggiunta il 04/12/2026, per archiviazione, conservazione, formati, pubblicità, licenza e Android minimo; [repository](https://github.com/SmallThingz/reverb) per il buffer su disco; [rilascio GitHub](https://github.com/SmallThingz/reverb/releases/tag/v0.1.3) per l'APK.
- **Echo 2.1.0:** [scheda F-Droid](https://f-droid.org/en/packages/eu.mrogalski.saidit/), aggiunta il 02/12/2026, per licenza e Android minimo; [repository](https://github.com/mafik/echo) per buffer nella RAM e disponibilità gratuita; [preimpostazioni audio](https://github.com/mafik/echo/blob/df6e2ca28a32/SaidIt/src/main/java/eu/mrogalski/saidit/AudioPreset.java) e [controlli di salvataggio](https://github.com/mafik/echo/blob/df6e2ca28a32/SaidIt/src/main/java/eu/mrogalski/saidit/SaidItFragment.java) per Opus, WAV e durate preimpostate.
- **Gecko:** [scheda F-Droid](https://f-droid.org/en/packages/com.anant.gecko/), 1.0.5 aggiunta il 20/11/2026, per buffer nella RAM, durate, WAV, pubblicità, licenza e Android minimo; [rilascio GitHub](https://github.com/anantdark/Gecko/releases/tag/v1.0.7-build7) per 1.0.7, pubblicata il 08/11/2026.
- **good-echo 2.0.0:** [scheda F-Droid](https://f-droid.org/en/packages/com.goodecho.app/), aggiunta il 10/07/2026, per licenza e Android minimo; [repository](https://github.com/shkarlsson/good-echo) per cronologia Opus compressa nella RAM, file Opus, quantità di RAM regolabile, pubblicità e acquisti.
- **Alibi 0.5.3:** [scheda F-Droid](https://f-droid.org/en/packages/app.myzel394.alibi/), aggiunta il 16/09/2024, per licenza e Android minimo; [stringhe del codice](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/res/values/strings.xml) per archiviazione privata e durata configurabile; [selettore di durata](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/java/app/myzel394/alibi/ui/components/SettingsScreen/Tiles/MaxDurationTile.kt) per limiti selezionabili; [codice delle impostazioni](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/java/app/myzel394/alibi/db/AppSettings.kt) per formati; [registratore video](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/java/app/myzel394/alibi/services/VideoRecorderService.kt) per audio facoltativo; [README](https://github.com/Myzel394/Alibi/blob/v0.5.3/README.md) per canali di installazione; [scheda Google Play](https://play.google.com/store/apps/details?id=app.myzel394.alibi) per l'etichetta degli annunci.
- **Life Recorder 2.1.21:** [sito dell'autore](https://liferecorderapp.com/) per archiviazione privata sul dispositivo, durata di 60 minuti, disponibilità iPhone e prezzi PRO; [termini d'uso](https://liferecorderapp.com/terms.html) per licenza; [scheda Google Play](https://play.google.com/store/apps/details?id=com.record.liferecorder), aggiornata il 22/12/2026, per versione, Android minimo, installazione ed etichetta degli annunci.
