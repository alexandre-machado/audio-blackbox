---
layout: default
permalink: /de/comparison/
lang: de
comparison: true
title: Rückwirkende Android-Rekorder
description: Vergleich von sieben rückwirkenden Android-Rekordern nach Speicherung, Verlauf, Dateiformaten, Kosten und Bezugsquellen anhand offizieller Quellen.
---

# Rückwirkende Android-Rekorder

Mit diesen sieben Apps lässt sich kürzlich aufgenommener Ton speichern, nachdem er zu hören war. Die Angaben stammen aus den veröffentlichten Quellen der Projekte, abgerufen am 29.12.2026. „Nicht angegeben“ bedeutet, dass diese Quellen keine Antwort liefern. Diese Seite wird vom Entwickler von Audio Blackbox veröffentlicht.

## Auf einen Blick

| App | Jüngstes Audio | Verlaufsdauer | Gespeicherte Dateien |
| --- | --- | --- | --- |
| [Audio Blackbox](#audio-blackbox) | RAM bis zum Speichern | Fünf-Minuten-Schritte; Grenze je nach Gerät und Qualität | AAC (.aac) oder Opus (.ogg) |
| [Reverb](#reverb) | Gerätespeicher | Zeit- oder Größenlimit | WAV; FLAC für kompatibles 16-Bit-PCM |
| [Echo](#echo) | RAM | 1, 5 oder 30 Min.; 2 oder 6 Std.; gesamter RAM-Puffer; RAM-Limit einstellbar | Opus (.ogg) oder WAV (.wav) |
| [Gecko](#gecko) | RAM | 1, 5 oder 30 Min.; 2 oder 6 Std.; individuell oder gesamter Puffer | WAV |
| [good-echo](#good-echo) | Komprimiertes Audio im RAM | RAM-Einstellung; genaue Dauer nicht angegeben | Opus (.opus) |
| [Alibi](#alibi) | Gerätespeicher | Einstellbar von 1 Min. bis 23 Std. 59 Min. | AAC (.aac) ab Android 8 standardmäßig; Video MP4 ab Android 10, darunter 3GP |
| [Life Recorder](#life-recorder) | Privater Dateispeicher der App auf dem Telefon | Bis 60 Min.; individuelle Dauer beim Speichern | Nicht angegeben |

## Details zu den Apps

Die Angaben stehen bei allen Apps in derselben Reihenfolge. Die Dauer ist eine veröffentlichte Option zum Speichern oder eine Puffereinstellung und keine Zusage, dass jedes Gerät so viel Audio vorhält.

<section class="comparison-app" id="audio-blackbox">
<h3>Audio Blackbox</h3>
<p>Für Menschen, die kürzlich aufgenommenen Ton bis zum gezielten Speichern im flüchtigen Arbeitsspeicher halten möchten, mit AAC- oder Opus-Ausgabe und der Möglichkeit, ab diesem Moment weiter aufzunehmen.</p>
<dl>
<div><dt>Jüngstes Audio</dt><dd>Ringpuffer im RAM; nicht gespeicherter Ton geht bei einem Neustart der App verloren. Speichern und Live schreiben in den Gerätespeicher.</dd></div>
<div><dt>Verlaufsdauer</dt><dd>Beginnt bei fünf Minuten und lässt sich in Fünf-Minuten-Schritten bis zur sicheren RAM-Grenze für Gerät und Qualität einstellen.</dd></div>
<div><dt>Gespeicherte Dateien</dt><dd>AAC (.aac) oder Opus (.ogg), sofern ein Opus-Encoder verfügbar ist.</dd></div>
<div><dt>Werbung</dt><dd>Keine Werbung.</dd></div>
<div><dt>Lizenz</dt><dd>GPL-3.0.</dd></div>
<div><dt>Preis und Käufe</dt><dd>Kostenlose Installation und Nutzung; Live ist auf 2 Stunden begrenzt, sofern nicht das optionale Pro-Upgrade per Einmalkauf erworben wird.</dd></div>
<div><dt>Android-Mindestversion</dt><dd>Android 10.</dd></div>
<div><dt>Installation</dt><dd><a href="https://play.google.com/store/apps/details?id=cc.machado.audioblackbox">Google Play</a>.</dd></div>
<div><dt>Version und Datum</dt><dd>2222; am 26.12.2026 an Google Play gesendet.</dd></div>
</dl>
<p><a class="comparison-play" href="https://play.google.com/store/apps/details?id=cc.machado.audioblackbox">Audio Blackbox bei Google Play herunterladen</a></p>
</section>

<section class="comparison-app" id="reverb">
<h3>Reverb</h3>
<p>Für Menschen, die einen Verlauf im Gerätespeicher möchten, der nach einem App-Neustart wiederhergestellt wird, mit Auswahl anhand der Wellenform und Export als WAV oder kompatibles FLAC.</p>
<dl>
<div><dt>Jüngstes Audio</dt><dd>Puffer im Gerätespeicher; der Verlauf wird nach App-Neustarts wiederhergestellt.</dd></div>
<div><dt>Verlaufsdauer</dt><dd>Aufbewahrung nach Zeit oder Größe einstellbar; ein fester Höchstwert ist nicht angegeben.</dd></div>
<div><dt>Gespeicherte Dateien</dt><dd>WAV; FLAC für kompatibles 16-Bit-PCM.</dd></div>
<div><dt>Werbung</dt><dd>Keine Werbung.</dd></div>
<div><dt>Lizenz</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Preis und Käufe</dt><dd>Kostenloser Download bei F-Droid; Käufe nicht angegeben.</dd></div>
<div><dt>Android-Mindestversion</dt><dd>Android 9.</dd></div>
<div><dt>Installation</dt><dd><a href="https://f-droid.org/en/packages/app.smallthingz.reverb/">F-Droid</a> oder <a href="https://github.com/SmallThingz/reverb/releases/tag/v0.1.3">GitHub Releases</a>.</dd></div>
<div><dt>Version und Datum</dt><dd>0.1.3; am 04.12.2026 bei F-Droid hinzugefügt.</dd></div>
</dl>
</section>

<section class="comparison-app" id="echo">
<h3>Echo</h3>
<p>Für Menschen, die einen kostenlosen Open-Source-Puffer im RAM mit festen Speicherdauern und Opus- oder WAV-Dateien möchten.</p>
<dl>
<div><dt>Jüngstes Audio</dt><dd>Ringpuffer im RAM.</dd></div>
<div><dt>Verlaufsdauer</dt><dd>Speichert die letzten 1, 5 oder 30 Minuten, 2 oder 6 Stunden oder das gesamte Audio im RAM; das RAM-Limit ist einstellbar.</dd></div>
<div><dt>Gespeicherte Dateien</dt><dd>Opus (.ogg) oder unkomprimiertes WAV (.wav).</dd></div>
<div><dt>Werbung</dt><dd>Nicht angegeben.</dd></div>
<div><dt>Lizenz</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Preis und Käufe</dt><dd>Laut Quellrepository kostenlos; Käufe nicht angegeben.</dd></div>
<div><dt>Android-Mindestversion</dt><dd>Android 11 für Version 2.1.0.</dd></div>
<div><dt>Installation</dt><dd><a href="https://f-droid.org/en/packages/eu.mrogalski.saidit/">F-Droid</a>.</dd></div>
<div><dt>Version und Datum</dt><dd>2.1.0; am 02.12.2026 bei F-Droid hinzugefügt.</dd></div>
</dl>
</section>

<section class="comparison-app" id="gecko">
<h3>Gecko</h3>
<p>Für Menschen, die einen RAM-Puffer mit festen oder individuellen Speicherdauern und der Möglichkeit zur anschließenden Aufnahme möchten.</p>
<dl>
<div><dt>Jüngstes Audio</dt><dd>Ringpuffer im RAM.</dd></div>
<div><dt>Verlaufsdauer</dt><dd>Speichert die letzten 1, 5 oder 30 Minuten, 2 oder 6 Stunden, einen individuellen Zeitraum oder den gesamten Puffer; RAM-Budget und Abtastrate sind einstellbar.</dd></div>
<div><dt>Gespeicherte Dateien</dt><dd>WAV.</dd></div>
<div><dt>Werbung</dt><dd>Keine Werbung.</dd></div>
<div><dt>Lizenz</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Preis und Käufe</dt><dd>Kostenloser Download bei F-Droid; Käufe nicht angegeben.</dd></div>
<div><dt>Android-Mindestversion</dt><dd>Android 10.</dd></div>
<div><dt>Installation</dt><dd><a href="https://f-droid.org/en/packages/com.anant.gecko/">F-Droid</a> oder <a href="https://github.com/anantdark/Gecko/releases">GitHub Releases</a>.</dd></div>
<div><dt>Version und Datum</dt><dd>1.0.5 bei F-Droid, hinzugefügt am 20.11.2026; 1.0.7 bei GitHub Releases, veröffentlicht am 08.11.2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="good-echo">
<h3>good-echo</h3>
<p>Für Menschen, die einen kostenlosen Echo-Ableger mit komprimiertem Opus-Audio in einem einstellbaren RAM-Puffer möchten.</p>
<dl>
<div><dt>Jüngstes Audio</dt><dd>Komprimierte Opus-Frames im RAM.</dd></div>
<div><dt>Verlaufsdauer</dt><dd>Über das RAM-Budget einstellbar; genaue Dauer nicht angegeben.</dd></div>
<div><dt>Gespeicherte Dateien</dt><dd>Opus in einem Ogg-Container (.opus).</dd></div>
<div><dt>Werbung</dt><dd>Keine Werbung.</dd></div>
<div><dt>Lizenz</dt><dd>GPL-3.0-or-later.</dd></div>
<div><dt>Preis und Käufe</dt><dd>Kostenlos; laut Projekt wurden Google-Play-Käufe entfernt.</dd></div>
<div><dt>Android-Mindestversion</dt><dd>Android 11.</dd></div>
<div><dt>Installation</dt><dd><a href="https://f-droid.org/en/packages/com.goodecho.app/">F-Droid</a>.</dd></div>
<div><dt>Version und Datum</dt><dd>2.0.0; am 10.07.2026 bei F-Droid hinzugefügt.</dd></div>
</dl>
</section>

<section class="comparison-app" id="alibi">
<h3>Alibi</h3>
<p>Für Menschen, die kürzlich aufgenommenen Ton oder Video mit optionalem Ton speichern möchten, auch als Dashcam.</p>
<dl>
<div><dt>Jüngstes Audio</dt><dd>Aufnahmeblöcke werden standardmäßig im privaten, verschlüsselten Dateispeicher der App abgelegt; ein anderer Ordner ist wählbar.</dd></div>
<div><dt>Verlaufsdauer</dt><dd>Dauer von 1 Minute bis 23 Stunden und 59 Minuten einstellbar; die veröffentlichten 30 Minuten sind eine mögliche Einstellung.</dd></div>
<div><dt>Gespeicherte Dateien</dt><dd>Ab Android 8 standardmäßig AAC-Audio (.aac); andere Audioformate sind wählbar. Video ist ab Android 10 MP4, darunter 3GP.</dd></div>
<div><dt>Werbung</dt><dd>Bei Google Play erscheint keine Kennzeichnung „Enthält Werbung“.</dd></div>
<div><dt>Lizenz</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Preis und Käufe</dt><dd>Kostenloser Download bei Google Play; Käufe nicht angegeben.</dd></div>
<div><dt>Android-Mindestversion</dt><dd>Android 7.</dd></div>
<div><dt>Installation</dt><dd><a href="https://f-droid.org/en/packages/app.myzel394.alibi/">F-Droid</a>, <a href="https://play.google.com/store/apps/details?id=app.myzel394.alibi">Google Play</a> oder <a href="https://github.com/Myzel394/Alibi/releases">GitHub Releases</a>.</dd></div>
<div><dt>Version und Datum</dt><dd>0.5.3; am 16.09.2024 bei F-Droid hinzugefügt.</dd></div>
</dl>
</section>

<section class="comparison-app" id="life-recorder">
<h3>Life Recorder</h3>
<p>Für Menschen, die einen einstündigen Ringpuffer auf Android oder iPhone mit optionaler Transkription auf dem Gerät über PRO möchten.</p>
<dl>
<div><dt>Jüngstes Audio</dt><dd>Privater Dateispeicher der App auf dem Telefon.</dd></div>
<div><dt>Verlaufsdauer</dt><dd>60-Minuten-Ringpuffer; speichert die letzten 5, 10 oder eine individuelle Anzahl Minuten bis zu einer Stunde.</dd></div>
<div><dt>Gespeicherte Dateien</dt><dd>Nicht angegeben.</dd></div>
<div><dt>Werbung</dt><dd>Bei Google Play erscheint keine Kennzeichnung „Enthält Werbung“.</dd></div>
<div><dt>Lizenz</dt><dd>Proprietär; persönliche, nicht kommerzielle Nutzung nach den <a href="https://liferecorderapp.com/terms.html">Bedingungen des Anbieters</a>.</dd></div>
<div><dt>Preis und Käufe</dt><dd>Hören, Speichern, Zuschneiden und Teilen kostenlos; PRO-Abo für 2,49 US-Dollar/Monat oder 14,99 US-Dollar/Jahr, mit länderabhängigen Preisen.</dd></div>
<div><dt>Android-Mindestversion</dt><dd>Android 8.0.</dd></div>
<div><dt>Installation</dt><dd><a href="https://play.google.com/store/apps/details?id=com.record.liferecorder">Google Play</a>; auch für iPhone über die <a href="https://liferecorderapp.com/">Anbieterseite</a>.</dd></div>
<div><dt>Version und Datum</dt><dd>2.1.21; Google-Play-Eintrag aktualisiert am 22.12.2026.</dd></div>
</dl>
</section>

## Quellen

Offizielle Seiten abgerufen am 29.12.2026. Die folgenden Datumsangaben zu den Versionen sind die von den Quellen veröffentlichten.

- **Audio Blackbox 2222:** [Produktionslauf](https://github.com/alexandre-machado/audio-blackbox/actions/runs/51996817523), am 26.12.2026 an Google Play gesendet, für Version und Datum; [Google-Play-Eintrag](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) für RAM-Puffer, Dauer, Formate, Werbung, Lizenz, kostenloses Live-Limit und Käufe; [Android-Build-Einstellungen](https://github.com/alexandre-machado/audio-blackbox/blob/main/app/build.gradle.kts) für das Mindest-SDK.
- **Reverb 0.1.3:** [F-Droid-Eintrag](https://f-droid.org/en/packages/app.smallthingz.reverb/), hinzugefügt am 04.12.2026, für Gerätespeicher, Aufbewahrung, Formate, Werbung, Lizenz und Android-Mindestversion; [Repository](https://github.com/SmallThingz/reverb) für den Puffer im Gerätespeicher; [GitHub-Release](https://github.com/SmallThingz/reverb/releases/tag/v0.1.3) für die APK.
- **Echo 2.1.0:** [F-Droid-Eintrag](https://f-droid.org/en/packages/eu.mrogalski.saidit/), hinzugefügt am 02.12.2026, für Lizenz und Android-Mindestversion; [Repository](https://github.com/mafik/echo) für RAM-Puffer und kostenlose Verfügbarkeit; [Audio-Voreinstellungen](https://github.com/mafik/echo/blob/df6e2ca28a32/SaidIt/src/main/java/eu/mrogalski/saidit/AudioPreset.java) und [Speicherfunktionen](https://github.com/mafik/echo/blob/df6e2ca28a32/SaidIt/src/main/java/eu/mrogalski/saidit/SaidItFragment.java) für Opus, WAV und feste Zeiträume.
- **Gecko:** [F-Droid-Eintrag](https://f-droid.org/en/packages/com.anant.gecko/), 1.0.5 hinzugefügt am 20.11.2026, für RAM-Puffer, Zeiträume, WAV, Werbung, Lizenz und Android-Mindestversion; [GitHub-Release](https://github.com/anantdark/Gecko/releases/tag/v1.0.7-build7) für 1.0.7, veröffentlicht am 08.11.2026.
- **good-echo 2.0.0:** [F-Droid-Eintrag](https://f-droid.org/en/packages/com.goodecho.app/), hinzugefügt am 10.07.2026, für Lizenz und Android-Mindestversion; [Repository](https://github.com/shkarlsson/good-echo) für komprimierten Opus-Verlauf im RAM, Opus-Dateien, einstellbares RAM-Budget, Werbung und Käufe.
- **Alibi 0.5.3:** [F-Droid-Eintrag](https://f-droid.org/en/packages/app.myzel394.alibi/), hinzugefügt am 16.09.2024, für Lizenz und Android-Mindestversion; [Quelltexte](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/res/values/strings.xml) für privaten Dateispeicher und einstellbare Dauer; [Dauerauswahl](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/java/app/myzel394/alibi/ui/components/SettingsScreen/Tiles/MaxDurationTile.kt) für auswählbare Grenzen; [Einstellungscode](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/java/app/myzel394/alibi/db/AppSettings.kt) für Formate; [Videorekorder](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/java/app/myzel394/alibi/services/VideoRecorderService.kt) für optionalen Ton; [README](https://github.com/Myzel394/Alibi/blob/v0.5.3/README.md) für Bezugsquellen; [Google-Play-Eintrag](https://play.google.com/store/apps/details?id=app.myzel394.alibi) für die Werbekennzeichnung.
- **Life Recorder 2.1.21:** [Anbieterseite](https://liferecorderapp.com/) für den privaten Dateispeicher auf dem Gerät, 60-Minuten-Dauer, iPhone-Verfügbarkeit und PRO-Preise; [Nutzungsbedingungen](https://liferecorderapp.com/terms.html) für die Lizenz; [Google-Play-Eintrag](https://play.google.com/store/apps/details?id=com.record.liferecorder), aktualisiert am 22.12.2026, für Version, Android-Mindestversion, Installation und Werbekennzeichnung.
