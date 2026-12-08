# mg3Yaz — contexte pour Claude Code

Appli Android Auto perso de Yaz (fork de [macchinina/layby](https://github.com/macchinina/layby), licence MIT).
Voiture : **MG3 Hybride Luxury**, écran large avec la carte média d'Android Auto à droite.
Tout ce que voit Yaz (téléphone et voiture) est **en français**.

## Règles qui ne changent pas
- **Sécurité** : l'image (vidéo, page web) est cachée quand la voiture roule ; le son continue.
  C'est la **vitesse de la voiture** (`CAR_SPEED`) qui décide. Pas de GPS du téléphone pour la vitesse
  (Yaz l'a refusé), pas de bouton « P ». Si la vitesse est inconnue → son seul.
  Un bouton manuel « son seul » existe en plus, jamais à la place de la détection automatique.
  Ne pas ajouter de mode qui affiche l'image en roulant.
- **Poste fixe** (option, pour un écran hors voiture) : image si le téléphone n'a pas bougé depuis 3 min.
- Statistiques Layby (PostHog) **désactivées** (`Stats.isOn = false`). Mises à jour Layby désactivées.

## Ce que fait l'appli
- Écran voiture unique (`MainScreen` dans `CarApp.kt`, NavigationTemplate + surface) : la **mosaïque**
  (`DashboardView`) — photo de fond entière et proportionnelle, heure, date, position, boussole, météo
  (Open-Meteo), fil franceinfo (caché en roulant), barre « en cours de lecture », rangée de grandes tuiles
  (services, Deezer, scènes Maison favorites).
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

## Idées en attente
Mode « données mobiles » (480p) pour l'Algérie, bloqueur de pubs visible dans les réglages, suppression
du code mort hérité de Layby (Live TV, livres, Spaceship, recopie d'écran), bouton portail Somfy via HA.
