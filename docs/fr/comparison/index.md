---
layout: default
permalink: /fr/comparison/
lang: fr
comparison: true
title: Enregistreurs rétroactifs pour Android
description: Comparez sept enregistreurs rétroactifs pour Android selon le stockage, la durée, les formats, le prix et l'installation, à partir de sources officielles.
---

# Enregistreurs rétroactifs pour Android

Ces sept applications permettent de sauvegarder un son récent après qu'il s'est produit. Les informations proviennent des sources publiées par chaque projet, consultées le 29/12/2026. « Non indiqué » signifie que ces sources ne permettent pas de répondre. Cette page est publiée par le créateur d'Audio Blackbox.

## Vue d'ensemble

| App | Audio récent | Durée d'historique | Fichiers sauvegardés |
| --- | --- | --- | --- |
| [Audio Blackbox](#audio-blackbox) | RAM jusqu'à la sauvegarde | Paliers de cinq minutes ; limite selon l'appareil et la qualité | AAC (.aac) ou Opus (.ogg) |
| [Reverb](#reverb) | Stockage de l'appareil | Limite de temps ou de taille | WAV ; FLAC pour PCM 16 bits compatible |
| [Echo](#echo) | RAM | 1, 5 ou 30 min ; 2 ou 6 h ; toute la mémoire ; limite de mémoire réglable | Opus (.ogg) ou WAV (.wav) |
| [Gecko](#gecko) | RAM | 1, 5 ou 30 min ; 2 ou 6 h ; durée personnalisée ou tout le tampon | WAV |
| [good-echo](#good-echo) | Audio compressé en RAM | Réglage de RAM ; durée exacte non indiquée | Opus (.opus) |
| [Alibi](#alibi) | Stockage de l'appareil | Réglable de 1 min à 23 h 59 min | AAC (.aac) par défaut dès Android 8 ; vidéo MP4 dès Android 10, 3GP avant |
| [Life Recorder](#life-recorder) | Stockage privé de l'app sur le téléphone | Jusqu'à 60 min ; durée personnalisée à la sauvegarde | Non indiqué |

## Détails des applications

Les champs suivent le même ordre pour chaque application. Une durée correspond à une option publiée de sauvegarde ou de réglage du tampon ; elle ne garantit pas que tous les appareils conservent autant d'audio.

<section class="comparison-app" id="audio-blackbox">
<h3>Audio Blackbox</h3>
<p>Pour les personnes qui veulent garder l'audio récent en mémoire volatile jusqu'à choisir de le sauvegarder, avec sortie AAC ou Opus et mode facultatif d'enregistrement continu.</p>
<dl>
<div><dt>Audio récent</dt><dd>Tampon circulaire en RAM ; l'audio non sauvegardé est perdu si l'app redémarre. Sauvegarder et Direct écrivent dans le stockage du téléphone.</dd></div>
<div><dt>Durée d'historique</dt><dd>Commence à cinq minutes et se règle par paliers de cinq minutes jusqu'à la limite de mémoire sûre selon l'appareil et la qualité.</dd></div>
<div><dt>Fichiers sauvegardés</dt><dd>AAC (.aac) ou Opus (.ogg), si un encodeur Opus est disponible.</dd></div>
<div><dt>Publicités</dt><dd>Aucune publicité.</dd></div>
<div><dt>Licence</dt><dd>GPL-3.0.</dd></div>
<div><dt>Prix et achats</dt><dd>Installation et utilisation gratuites ; Direct est limité à 2 heures, sauf avec le déblocage Pro facultatif par achat unique.</dd></div>
<div><dt>Android minimum</dt><dd>Android 10.</dd></div>
<div><dt>Installation</dt><dd><a href="https://play.google.com/store/apps/details?id=cc.machado.audioblackbox">Google Play</a>.</dd></div>
<div><dt>Version et date</dt><dd>2222 ; envoyée sur Google Play le 26/12/2026.</dd></div>
</dl>
<p><a class="comparison-play" href="https://play.google.com/store/apps/details?id=cc.machado.audioblackbox">Obtenir Audio Blackbox sur Google Play</a></p>
</section>

<section class="comparison-app" id="reverb">
<h3>Reverb</h3>
<p>Pour les personnes qui veulent un historique sur le stockage de l'appareil, retrouvé après un redémarrage de l'app, avec sélection sur forme d'onde et export WAV ou FLAC compatible.</p>
<dl>
<div><dt>Audio récent</dt><dd>Tampon sur le stockage de l'appareil ; l'historique est restauré après un redémarrage de l'app.</dd></div>
<div><dt>Durée d'historique</dt><dd>Conservation configurable selon le temps ou la taille ; aucun maximum fixe n'est indiqué.</dd></div>
<div><dt>Fichiers sauvegardés</dt><dd>WAV ou FLAC pour PCM 16 bits compatible.</dd></div>
<div><dt>Publicités</dt><dd>Aucune publicité.</dd></div>
<div><dt>Licence</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Prix et achats</dt><dd>Téléchargement gratuit sur F-Droid ; achats non indiqués.</dd></div>
<div><dt>Android minimum</dt><dd>Android 9.</dd></div>
<div><dt>Installation</dt><dd><a href="https://f-droid.org/en/packages/app.smallthingz.reverb/">F-Droid</a> ou <a href="https://github.com/SmallThingz/reverb/releases/tag/v0.1.3">GitHub Releases</a>.</dd></div>
<div><dt>Version et date</dt><dd>0.1.3 ; ajoutée à F-Droid le 04/12/2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="echo">
<h3>Echo</h3>
<p>Pour les personnes qui veulent un tampon mémoire gratuit et open source, avec des durées prédéfinies pour sauvegarder des fichiers Opus ou WAV.</p>
<dl>
<div><dt>Audio récent</dt><dd>Tampon circulaire en mémoire.</dd></div>
<div><dt>Durée d'historique</dt><dd>Sauvegarde les dernières 1, 5 ou 30 minutes, 2 ou 6 heures, ou tout l'audio en mémoire ; la limite de mémoire est réglable.</dd></div>
<div><dt>Fichiers sauvegardés</dt><dd>Opus (.ogg) ou WAV (.wav) non compressé.</dd></div>
<div><dt>Publicités</dt><dd>Non indiqué.</dd></div>
<div><dt>Licence</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Prix et achats</dt><dd>Gratuit selon son dépôt source ; achats non indiqués.</dd></div>
<div><dt>Android minimum</dt><dd>Android 11 pour la version 2.1.0.</dd></div>
<div><dt>Installation</dt><dd><a href="https://f-droid.org/en/packages/eu.mrogalski.saidit/">F-Droid</a>.</dd></div>
<div><dt>Version et date</dt><dd>2.1.0 ; ajoutée à F-Droid le 02/12/2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="gecko">
<h3>Gecko</h3>
<p>Pour les personnes qui veulent un tampon en RAM avec durées prédéfinies ou personnalisées et la possibilité de continuer l'enregistrement.</p>
<dl>
<div><dt>Audio récent</dt><dd>Tampon circulaire en mémoire.</dd></div>
<div><dt>Durée d'historique</dt><dd>Sauvegarde les dernières 1, 5 ou 30 minutes, 2 ou 6 heures, une durée personnalisée ou tout le tampon ; la limite de RAM et la fréquence d'échantillonnage sont réglables.</dd></div>
<div><dt>Fichiers sauvegardés</dt><dd>WAV.</dd></div>
<div><dt>Publicités</dt><dd>Aucune publicité.</dd></div>
<div><dt>Licence</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Prix et achats</dt><dd>Téléchargement gratuit sur F-Droid ; achats non indiqués.</dd></div>
<div><dt>Android minimum</dt><dd>Android 10.</dd></div>
<div><dt>Installation</dt><dd><a href="https://f-droid.org/en/packages/com.anant.gecko/">F-Droid</a> ou <a href="https://github.com/anantdark/Gecko/releases">GitHub Releases</a>.</dd></div>
<div><dt>Version et date</dt><dd>1.0.5 sur F-Droid, ajoutée le 20/11/2026 ; 1.0.7 sur GitHub Releases, publiée le 08/11/2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="good-echo">
<h3>good-echo</h3>
<p>Pour les personnes qui veulent une version dérivée gratuite d'Echo conservant l'audio Opus compressé dans un tampon RAM configurable.</p>
<dl>
<div><dt>Audio récent</dt><dd>Trames Opus compressées en RAM.</dd></div>
<div><dt>Durée d'historique</dt><dd>Réglable selon le budget RAM ; durée exacte non indiquée.</dd></div>
<div><dt>Fichiers sauvegardés</dt><dd>Opus dans un conteneur Ogg (.opus).</dd></div>
<div><dt>Publicités</dt><dd>Aucune publicité.</dd></div>
<div><dt>Licence</dt><dd>GPL-3.0-or-later.</dd></div>
<div><dt>Prix et achats</dt><dd>Gratuit ; le projet indique avoir supprimé les achats Google Play.</dd></div>
<div><dt>Android minimum</dt><dd>Android 11.</dd></div>
<div><dt>Installation</dt><dd><a href="https://f-droid.org/en/packages/com.goodecho.app/">F-Droid</a>.</dd></div>
<div><dt>Version et date</dt><dd>2.0.0 ; ajoutée à F-Droid le 10/07/2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="alibi">
<h3>Alibi</h3>
<p>Pour les personnes qui veulent sauvegarder de l'audio récent ou une vidéo avec son facultatif, y compris pour utiliser le téléphone comme caméra embarquée.</p>
<dl>
<div><dt>Audio récent</dt><dd>Les lots d'enregistrement vont par défaut dans le stockage privé et chiffré de l'app ; un autre dossier peut être choisi.</dd></div>
<div><dt>Durée d'historique</dt><dd>Durée configurable de 1 minute à 23 heures et 59 minutes ; l'exemple publié de 30 minutes est un réglage possible.</dd></div>
<div><dt>Fichiers sauvegardés</dt><dd>Audio AAC (.aac) par défaut dès Android 8 ; d'autres formats audio peuvent être choisis. Vidéo MP4 dès Android 10 ou 3GP avant.</dd></div>
<div><dt>Publicités</dt><dd>Aucune mention « Contient des annonces » sur Google Play.</dd></div>
<div><dt>Licence</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Prix et achats</dt><dd>Téléchargement gratuit sur Google Play ; achats non indiqués.</dd></div>
<div><dt>Android minimum</dt><dd>Android 7.</dd></div>
<div><dt>Installation</dt><dd><a href="https://f-droid.org/en/packages/app.myzel394.alibi/">F-Droid</a>, <a href="https://play.google.com/store/apps/details?id=app.myzel394.alibi">Google Play</a> ou <a href="https://github.com/Myzel394/Alibi/releases">GitHub Releases</a>.</dd></div>
<div><dt>Version et date</dt><dd>0.5.3 ; ajoutée à F-Droid le 16/09/2024.</dd></div>
</dl>
</section>

<section class="comparison-app" id="life-recorder">
<h3>Life Recorder</h3>
<p>Pour les personnes qui veulent un tampon circulaire d'une heure sur Android ou iPhone, avec transcription facultative sur l'appareil via PRO.</p>
<dl>
<div><dt>Audio récent</dt><dd>Stockage privé de l'app sur le téléphone.</dd></div>
<div><dt>Durée d'historique</dt><dd>Tampon circulaire de 60 minutes ; sauvegarde les dernières 5, 10 ou un nombre personnalisé de minutes jusqu'à une heure.</dd></div>
<div><dt>Fichiers sauvegardés</dt><dd>Non indiqué.</dd></div>
<div><dt>Publicités</dt><dd>Aucune mention « Contient des annonces » sur Google Play.</dd></div>
<div><dt>Licence</dt><dd>Propriétaire ; usage personnel et non commercial selon les <a href="https://liferecorderapp.com/terms.html">conditions de l'auteur</a>.</dd></div>
<div><dt>Prix et achats</dt><dd>Écoute, sauvegarde, découpe et partage gratuits ; abonnement PRO à 2,49 $ US/mois ou 14,99 $ US/an, avec des prix variables selon le pays.</dd></div>
<div><dt>Android minimum</dt><dd>Android 8.0.</dd></div>
<div><dt>Installation</dt><dd><a href="https://play.google.com/store/apps/details?id=com.record.liferecorder">Google Play</a> ; également disponible sur iPhone via le <a href="https://liferecorderapp.com/">site de l'auteur</a>.</dd></div>
<div><dt>Version et date</dt><dd>2.1.21 ; fiche Google Play mise à jour le 22/12/2026.</dd></div>
</dl>
</section>

## Sources

Pages officielles consultées le 29/12/2026. Les dates de version ci-dessous sont celles publiées par les sources.

- **Audio Blackbox 2222 :** [exécution de publication](https://github.com/alexandre-machado/audio-blackbox/actions/runs/51996817523), envoyée sur Google Play le 26/12/2026, pour la version et la date ; [fiche Google Play](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) pour le tampon RAM, la durée, les formats, les publicités, la licence, la limite gratuite de Direct et les achats ; [configuration Android](https://github.com/alexandre-machado/audio-blackbox/blob/main/app/build.gradle.kts) pour le SDK minimum.
- **Reverb 0.1.3 :** [fiche F-Droid](https://f-droid.org/en/packages/app.smallthingz.reverb/), ajoutée le 04/12/2026, pour le stockage, la conservation, les formats, les publicités, la licence et Android minimum ; [dépôt source](https://github.com/SmallThingz/reverb) pour le tampon sur disque ; [publication GitHub](https://github.com/SmallThingz/reverb/releases/tag/v0.1.3) pour l'APK.
- **Echo 2.1.0 :** [fiche F-Droid](https://f-droid.org/en/packages/eu.mrogalski.saidit/), ajoutée le 02/12/2026, pour la licence et Android minimum ; [dépôt source](https://github.com/mafik/echo) pour le tampon mémoire et l'accès gratuit ; [préréglages audio](https://github.com/mafik/echo/blob/df6e2ca28a32/SaidIt/src/main/java/eu/mrogalski/saidit/AudioPreset.java) et [commandes de sauvegarde](https://github.com/mafik/echo/blob/df6e2ca28a32/SaidIt/src/main/java/eu/mrogalski/saidit/SaidItFragment.java) pour Opus, WAV et les durées prédéfinies.
- **Gecko :** [fiche F-Droid](https://f-droid.org/en/packages/com.anant.gecko/), 1.0.5 ajoutée le 20/11/2026, pour le tampon mémoire, les durées, WAV, les publicités, la licence et Android minimum ; [publication GitHub](https://github.com/anantdark/Gecko/releases/tag/v1.0.7-build7) pour 1.0.7, publiée le 08/11/2026.
- **good-echo 2.0.0 :** [fiche F-Droid](https://f-droid.org/en/packages/com.goodecho.app/), ajoutée le 10/07/2026, pour la licence et Android minimum ; [dépôt source](https://github.com/shkarlsson/good-echo) pour l'historique Opus compressé en RAM, les fichiers Opus, la mémoire réglable, les publicités et les achats.
- **Alibi 0.5.3 :** [fiche F-Droid](https://f-droid.org/en/packages/app.myzel394.alibi/), ajoutée le 16/09/2024, pour la licence et Android minimum ; [textes du code](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/res/values/strings.xml) pour le stockage privé et la durée configurable ; [sélecteur de durée](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/java/app/myzel394/alibi/ui/components/SettingsScreen/Tiles/MaxDurationTile.kt) pour les limites sélectionnables ; [code des réglages](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/java/app/myzel394/alibi/db/AppSettings.kt) pour les formats ; [enregistreur vidéo](https://github.com/Myzel394/Alibi/blob/v0.5.3/app/src/main/java/app/myzel394/alibi/services/VideoRecorderService.kt) pour le son facultatif ; [README](https://github.com/Myzel394/Alibi/blob/v0.5.3/README.md) pour les canaux d'installation ; [fiche Google Play](https://play.google.com/store/apps/details?id=app.myzel394.alibi) pour la mention des publicités.
- **Life Recorder 2.1.21 :** [site de l'auteur](https://liferecorderapp.com/) pour le tampon privé sur l'appareil, la durée de 60 minutes, la disponibilité sur iPhone et les prix PRO ; [conditions d'utilisation](https://liferecorderapp.com/terms.html) pour la licence ; [fiche Google Play](https://play.google.com/store/apps/details?id=com.record.liferecorder), mise à jour le 22/12/2026, pour la version, Android minimum, l'installation et la mention des publicités.
