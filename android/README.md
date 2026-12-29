# NOVA pour Android

Application Android 12+ qui affiche la page NOVA (`../index.html`, copiée à la compilation) et lui permet de piloter la tablette.

## Installer

1. Télécharger [NOVA.apk](https://stephuss.github.io/NOVA.apk) sur la tablette et l'ouvrir. Accepter l'installation depuis cette source.
2. Au premier lancement, autoriser le micro et la position (la position sert à la météo).
3. Pour la luminosité et la navigation : ⚙ Réglages de NOVA > « Autorisations de la tablette ».
4. À partir d'Android 13, si la tablette affiche « Paramètre restreint » pour l'accessibilité : Paramètres > Applications > NOVA > menu ⋮ >
   « Autoriser les paramètres restreints », puis recommencer.

Une fois l'accessibilité active, un bouton **N** flotte au-dessus des autres applications : toucher, parler. Il se déplace au doigt.

## Commandes

| Domaine | Exemples |
| --- | --- |
| Applis et web | ouvre YouTube · va sur lemonde.fr · cherche recette de crêpes · ouvre les paramètres |
| Son et écran | volume à 50 · monte le son · coupe le son · luminosité à 30 · pause · chanson suivante · allume la lampe |
| Temps | alarme à 7 h 30 · minuteur 5 minutes · rappelle-moi à 15 h de sortir les poubelles · ouvre l'agenda · ajoute un rendez-vous dentiste demain à 14 h |
| Navigation | accueil · retour · applications récentes · notifications · descends · remonte · appuie sur Envoyer · écris Bonjour · capture d'écran · verrouille |

Tout le reste (météo, notes, calculs…) est traité par la page NOVA.

## Compiler

Ouvrir le dossier `android` dans Android Studio, ou lancer `./gradlew testDebugUnitTest assembleDebug`.
L'APK est créé dans `app/build/outputs/apk/debug/`.

Android refuse une mise à jour signée par une autre clé : si l'APK a été compilé sur un autre ordinateur,
désinstaller NOVA d'abord (ses notes et réglages sont alors effacés).
