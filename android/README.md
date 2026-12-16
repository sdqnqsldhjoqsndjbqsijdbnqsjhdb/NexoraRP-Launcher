# NexoraRP Android (Minecraft Java Edition)

APK Android du lanceur Minecraft Java, basé sur [PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher) (`v3_openjdk`, commit `b12ad048157b3aa255d078c235dd4571e1900309`, licence LGPLv3).

## Fichier livré

- `release/NexoraRP-Android-1.0.0.apk`
- Paquet : `fr.nexorarp.launcher`
- Nom affiché : `NexoraRP`
- Version : `1.0.0-nexorarp`
- `minSdkVersion` : 21 (Android 5.0) — `targetSdkVersion` : 34 (Android 14), donc compatible Android 13 et plus.
- Signature : auto-signée (certificat `CN=NexoraRP`, SHA-256 `f124545977269e85348ac99d4431188a0d12928e6dbb1803c44edf2f60755a63`). La clé privée n'est pas stockée dans le dépôt. Pour publier une mise à jour avec la même identité, fournis la clé lors de la compilation (voir « Signature » ci-dessous) ; sans elle, il faut désinstaller l'ancienne version avant d'installer un APK signé avec une autre clé.
- SHA-256 de l'APK : `e28dcde17552af486795beae0f329e0da20ddb2de41e2a90650ef085fa58997f`

## Modifications par rapport à PojavLauncher

- Nom de l'application, textes visibles (toutes les traductions `res/values*/strings.xml`) et icônes remplacés par la marque NexoraRP.
- Identifiant d'application changé en `fr.nexorarp.launcher`.
- Connexion hors-ligne désactivée : le bouton de compte local est masqué et `LocalLoginFragment` redirige vers la connexion Microsoft.
- **Profils locaux existants bloqués** : `MinecraftAccount.isPremiumAccount()` exige `isMicrosoft=true`, un jeton d'accès valide (ni vide ni `"0"`), et exclut les comptes locaux et de démonstration. Le contrôle est appliqué au clic sur « Jouer » (`MainMenuFragment`) et au dernier point de lancement (`Tools.launchMinecraft`), qui refuse de démarrer quoi que ce soit sinon. Un ancien profil local resté sur l'appareil ne peut donc plus lancer le jeu.
- **Compte NexoraRP** : bouton « Compte NexoraRP » dans `SelectAuthFragment`, écran `NexoraLoginFragment` pour se connecter ou créer un compte via l'API (`POST /api/v1/auth/login`, `POST /api/v1/auth/register`), avec déconnexion. La session (jeton, expiration, profil) est stockée dans un fichier privé de l'application (`files/nexora-account.json`), lisible par le processus de jeu, et son expiration est contrôlée. Le compte NexoraRP est obligatoire au clic sur « Jouer » et dans `Tools.launchMinecraft`, comme le compte Microsoft premium.
- **Synchronisation automatique des mods depuis Dropbox** : avant chaque lancement, `NexoraMods.sync()` télécharge le fichier `mods.zip` depuis le lien de partage Dropbox configuré dans `DROPBOX_MODS_URL` (`NexoraMods.java`), avec conversion automatique de `dl=0` en `dl=1`, suivi des redirections Dropbox, ETag et jusqu'à 3 tentatives. Il vérifie l'archive ZIP et ses limites, installe les `.jar` dans `mods/` du dossier de jeu sélectionné et les fichiers `DynamX/`, écrit le manifeste `.nexorarp-managed.json` avec les empreintes SHA-256 et retire les anciens mods gérés qui ne sont plus dans le pack. Une erreur de téléchargement ou d'archive affiche un message et bloque le lancement, comme sur le launcher PC. **Le lien Dropbox n'est pas encore renseigné** : la constante `DROPBOX_MODS_URL` est vide en attendant le lien de partage ; le lancement affiche un message explicite tant qu'elle n'est pas remplie.
- Connexion automatique au serveur `play.nexora-rp.eu` port `22459` ajoutée aux arguments de lancement (`Tools.java`).
- JRE 8, 17 et 21 récupérés depuis l'APK de publication PojavLauncher `gladiolus` et intégrés à l'APK.

Le fichier [`pojavlauncher-nexorarp.patch`](pojavlauncher-nexorarp.patch) (format binaire, 78 fichiers) contient **toutes** les modifications de source et de ressources : les 49 fichiers `strings.xml` (tous les locales), les 17 PNG d'icônes (`mipmap-*/ic_launcher*.png`), `assets/pojavlauncher.png`, `assets/pojavtext.png`, `build.gradle`, les classes Java modifiées (`Tools`, `MinecraftAccount`, `MainMenuFragment`, `SelectAuthFragment`, `LocalLoginFragment`) et les nouveaux fichiers (`NexoraAccount.java`, `NexoraMods.java`, `NexoraLoginFragment.java`, `fragment_nexora_login.xml`, `fragment_select_auth_method.xml`).

Éléments tiers non inclus dans le patch (à ajouter avant compilation) :

- `app_pojavlauncher/libs/ltw-release.aar` : https://github.com/PojavLauncherTeam/LTW/releases/latest/download/ltw-release.aar
- `app_pojavlauncher/src/main/assets/components/jre`, `jre-new`, `jre-21` : extraits de l'APK PojavLauncher `gladiolus` (https://github.com/PojavLauncherTeam/PojavLauncher/releases/download/gladiolus/PojavLauncher.apk), dossier `assets/components/`.

## Procédure de build

Prérequis : JDK 8, JDK 17 et JDK 21, Android SDK (`platforms;android-34`, `build-tools;34.0.0`) et NDK `25.2.9519653`.

```bash
git clone --depth 1 --branch v3_openjdk https://github.com/PojavLauncherTeam/PojavLauncher.git pojav
cd pojav
git apply --binary /chemin/vers/pojavlauncher-nexorarp.patch

# Ajouter les éléments tiers
mkdir -p app_pojavlauncher/libs app_pojavlauncher/src/main/assets/components
curl -L -o app_pojavlauncher/libs/ltw-release.aar \
  https://github.com/PojavLauncherTeam/LTW/releases/latest/download/ltw-release.aar
curl -L -o /tmp/PojavLauncher.apk \
  https://github.com/PojavLauncherTeam/PojavLauncher/releases/download/gladiolus/PojavLauncher.apk
unzip -q -o /tmp/PojavLauncher.apk 'assets/components/jre*' -d /tmp/pojav-assets
cp -r /tmp/pojav-assets/assets/components/jre* app_pojavlauncher/src/main/assets/components/

# Indiquer le SDK et les JDK 8/17/21 (à adapter, ces réglages restent locaux)
echo "sdk.dir=/chemin/vers/android-sdk" > local.properties
echo "org.gradle.java.installations.paths=/chemin/vers/jdk8,/chemin/vers/jdk17,/chemin/vers/jdk21" >> gradle.properties

# Compiler
./gradlew :jre_lwjgl3glfw:build
./gradlew :app_pojavlauncher:assembleRelease
```

L'APK est produit dans `app_pojavlauncher/build/outputs/apk/release/app_pojavlauncher-release.apk`.

### Signature

Aucun fichier `nexora.keystore` n'est attendu dans le dépôt. `build.gradle` choisit la signature ainsi :

- **Sans variable d'environnement** : l'APK release est signé avec la clé de debug Android générée par Gradle. La compilation fonctionne donc sur un clone propre sans aucun keystore NexoraRP. Cet APK s'installe, mais avec une signature différente de celle de l'APK livré.
- **Avec une clé externe** (fichier stocké hors du dépôt) :

  ```bash
  NEXORA_KEYSTORE=/chemin/vers/ma-cle.keystore \
  NEXORA_KEYSTORE_PASSWORD='mot-de-passe' \
  NEXORA_KEY_ALIAS=nexorarp \
  NEXORA_KEY_PASSWORD='mot-de-passe' \
  ./gradlew :app_pojavlauncher:assembleRelease
  ```

  `NEXORA_KEY_ALIAS` vaut `nexorarp` par défaut, et `NEXORA_KEY_PASSWORD` reprend `NEXORA_KEYSTORE_PASSWORD` s'il n'est pas défini. Si `NEXORA_KEYSTORE` pointe vers un fichier introuvable, le build s'arrête avec une erreur.

## Limites connues

- L'APK n'a pas été testé sur un appareil ou un émulateur Android dans cet environnement.
- Installation de Forge 1.12.2 : elle passe toujours par l'installateur Forge intégré aux écrans PojavLauncher. La synchronisation automatique installe les mods et les données DynamX dans le dossier du profil sélectionné avant chaque lancement ; si le lien Dropbox est vide ou si `mods.zip` est indisponible, le lancement est bloqué (même comportement que le launcher PC).
- L'URL de l'API (`https://api.nexora-rp.eu`) est fixe dans l'APK : le réglage d'URL et les actualités/liens du launcher PC ne sont pas intégrés. La session NexoraRP est stockée dans un fichier privé de l'application, sans chiffrement matériel dédié.
- Le téléchargement initial de Minecraft et de Forge demande une connexion Internet et de la place de stockage sur l'appareil.

## Licence

Le fork Android reste soumis à la GNU LGPLv3 (voir `LICENSE-PojavLauncher.txt`). Le code source correspondant est le dépôt PojavLauncher au commit indiqué, avec le correctif inclus dans ce dossier.
