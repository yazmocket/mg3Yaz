# CockpitYaz (ex-mg3Yaz) — contexte pour Claude Code

Appli Android Auto perso de Yaz, nommée **CockpitYaz** (fork de [macchinina/layby](https://github.com/macchinina/layby), licence MIT).
Voiture : **MG3 Hybride Luxury**, écran large avec la carte média d'Android Auto à droite.
Tout ce que voit Yaz (téléphone et voiture) est **en français**.

## Règles qui ne changent pas
- **Sécurité** : l'image (vidéo, page web) est cachée quand la voiture roule ; le son continue.
  C'est la **vitesse de la voiture** (`CAR_SPEED`) qui décide. Pas de GPS du téléphone pour la vitesse
  (Yaz l'a refusé), pas de bouton « P ». Si la vitesse est inconnue → son seul.
  Un bouton manuel « son seul » existe en plus, jamais à la place de la détection automatique.
  Ne pas ajouter de mode qui affiche l'image en roulant.
- **Poste fixe** (option, pour un écran hors voiture sans vitesse) : image tout de suite, tant qu'aucune vitesse n'arrive.
- Statistiques Layby (PostHog) **désactivées** (`Stats.isOn = false`). Mises à jour Layby désactivées.

## Ce que fait l'appli
- Écran voiture unique (`MainScreen` dans `CarApp.kt`, NavigationTemplate + surface) : la **mosaïque**
  (`DashboardView`, tailles calculées depuis la hauteur de la zone libre : 1 unité = 1 %) — fond d'écran (Jack, `wallpaper.jpg`) dont la lumière suit l'heure (aube, jour, soir, nuit
  étoilée), heure, date, position, boussole, météo (Open-Meteo, lever/coucher du soleil), **phrase zen** du trajet
  (`Zen.kt`, cachée en roulant), barre « en cours de lecture », tuiles en verre sombre (services, Claude, Téléphone,
  Podcasts, Deezer, scènes Maison) ; mode étroit à côté de la carte média (tuiles sur 2 rangées).
- **Claude intégré** (`ClaudeAssistant.kt`, `ClaudeScreen`/`ClaudeActions` dans `CarApp.kt`) : écoute dès l'ouverture,
  connaît le contexte (`Cockpit`), agit avec des outils (ouvrir, lecture, podcast, youtube, maison, itinéraire Maps,
  phrase zen) et cherche sur le web (horaires, commerces, actualité : web_search, 0,01 $ par recherche). Voix sur le canal guidage, la musique baisse pendant qu'il parle. Modèle claude-haiku-5-5, clé API de Yaz sur le téléphone, plafond 1 $.
- YouTube = **YouTube TV** (youtube.com/tv, UA Tizen) + script **TizenTube** injecté (`TizenTube.kt`).
- Bandeaux cookies refusés automatiquement (`Consent.kt`).
- **Télé (IPTV)** (`Iptv.kt` : `Iptv` + `IptvPlayer`, `TeleScreen` dans `CarApp.kt`) : source M3U / Xtream de Yaz
  (Réglages → Télé), groupes puis chaînes en listes natives, image 16:9 sur un calque de `CarUi` à l'arrêt, son seul
  en roulant ; dossier « Télé » dans la carte média. Tuile **Zen IPTV** : ouvre l'appli Zen (app.zeniptv.mobile)
  sur le téléphone et l'affiche via la tuile Téléphone.
- Tuile à l'arrêt → vidéo ; en roulant → son seul, la mosaïque reste devant (`CarUi.refreshLayers`).
- Mise en page dans la zone libre d'Android Auto (`SurfaceCallback.onStableAreaChanged` → `CarUi.setSafeArea`).
- Deezer + paroles synchronisées (`DeezerView`, LRCLIB via `Lyrics.kt`, accès aux notifications).
- Maison : Home Assistant (REST) et Tuya cloud (`SmartHome.kt`), réglages sur le téléphone.
- Appli audio Android Auto (`MediaService` + `CarMedia`) : carte média à côté de Maps, services lançables en roulant (son seul).
- Téléphone : accueil épuré (`MainActivity`), `Mg3SettingsActivity` (Réglages mg3Yaz), palette « nuit d'hiver » (`PhoneUi`).
- `voyage-tv/` : appli tablette passagers (vidéos hors ligne + TV M3U/Xtream), workflow séparé.

## Compiler, installer, déboguer
- CI : chaque push sur `main` → GitHub Actions → APK sur Releases (`build-N`, `mg3Yaz-main.apk`).
- Local : `./gradlew assembleRelease` (JDK 17). Package : `app.mg3yaz` (namespace du code : `app.layby`).
- **Installation** : Android Auto n'accepte que les applis « installées par Google Play » ET lancées par
  l'installateur du téléphone. `adb install -i com.android.vending` ne suffit pas (initiatingPackage = shell).
  Il faut **UnknownAuto** (avec **Shizuku**) sur le téléphone. Vérifier :
  `adb shell dumpsys package app.mg3yaz | grep -E "installerPackageName|initiatingPackageName"`
  → attendu `com.android.vending` / `com.google.android.packageinstaller`.
- Shizuku se relance par adb : commande `libshizuku.so` affichée dans Shizuku → « Démarrer avec un ordinateur ».
- Permissions utiles : `pm grant app.mg3yaz com.google.android.gms.permission.CAR_SPEED`,
  `cmd notification allow_listener app.mg3yaz/app.layby.NowPlayingService`.
- La CI signe tous les builds avec la même clé debug (créée une fois, gardée en cache `mg3yaz-debug-key-v2`)
  → mise à jour sans désinstaller. Si le cache expire (7 jours sans build), désinstaller une fois.
- Tests sur l'iMac : simulateur DHU 2.1 dans `~/platform-tools/dhu` (config `mg3.ini`, écran large + vitesse),
  mode USB ; adb passe par le Wi-Fi pendant ce temps. Commandes via le tube `~/platform-tools/dhu.fifo`
  (`tap x y`, `speed N`, `screenshot fichier.png`). Le Honor cache les logs : journal de l'appli dans
  `/sdcard/Android/data/app.mg3yaz/files/mg3yaz-log.txt` ; fond d'écran `wallpaper.jpg` dans ce dossier.
- Déboguer en voiture : `adb logcat | grep -iE "mg3yaz|app.layby|AndroidRuntime"`.

- Façon de travailler avec Yaz : c'est lui qui décide ; exécuter ce qu'il demande, demander avant de faire
  autrement ou d'ajouter des choses. Réponses en français, courtes.

## Idées en attente
Mode « données mobiles » (480p) pour l'Algérie, bouton portail Somfy via HA.
