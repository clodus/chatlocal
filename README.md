# LocalOllama Android (100% Hors-Ligne)

Application Android Kotlin + Jetpack Compose + MediaPipe GenAI permettant d'exécuter un LLM localement sans aucune connexion Internet.

## Option 1 : Compiler l'APK dans le cloud sans installer Android Studio (GitHub Actions)
1. Créez un dépôt GitHub (privé ou public).
2. Envoyez tous les fichiers de cette archive (y compris le dossier caché `.github/workflows/build-apk.yml`) sur la branche `main`.
3. Allez dans l'onglet **Actions** de votre dépôt GitHub :
   - La compilation démarre automatiquement à chaque `push`, ou cliquez sur **Build Android APK** > **Run workflow** (vous pouvez même coller l'URL directe d'un fichier `.task` Hugging Face pour l'embarquer directement dans l'APK !).
4. Une fois terminé (~3 min), téléchargez **`LocalOllama-debug-apk`** en bas de la page d'exécution : décompressez-le pour récupérer `app-debug.apk` prêt à installer sur Android.

## Option 2 : Compiler en local avec Android Studio
1. Décompressez cette archive.
2. (Optionnel) Glissez votre modèle `.task` (ex. `Qwen2.5-0.5B-Instruct` depuis Hugging Face `litert-community`) dans `app/src/main/assets/models/`.
3. Ouvrez le dossier dans **Android Studio** -> menu **Build > Build App Bundle(s) / APK(s) > Build APK(s)**.
4. Récupérez l'APK signé dans `app/build/outputs/apk/debug/app-debug.apk`.
