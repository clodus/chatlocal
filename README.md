# LocalLLM (Version Vocale) — `com.perso.localllm.vocal`

Projet Android complet prêt à compiler dans **Android Studio**, conçu pour résoudre le blocage d'icône du lanceur Xiaomi (MIUI / HyperOS) et intégrer la **dictée vocale** directement dans l'interface de chat.

## Ce qui a été modifié et intégré
1. **Nouvel identifiant unique (`com.perso.localllm.vocal`)** :
   - Remplace totalement `com.example.localollama` dans `build.gradle.kts`, `AndroidManifest.xml` et l'arborescence Kotlin.
   - Icônes adaptatives Android (`mipmap-anydpi-v26`) + icônes PNG multi-densités (`mdpi` à `xxxhdpi`) et filtre `MAIN` / `LAUNCHER` strict pour garantir l'affichage immédiat de l'icône sur l'écran d'accueil Xiaomi.
2. **Dictée vocale intégrée (bouton Micro)** :
   - Reconnaissance vocale en direct via `SpeechRecognizer` avec aperçu temps réel pendant que vous parlez.
   - Bascule automatique sur la boîte de dialogue vocale système (`RecognizerIntent.ACTION_RECOGNIZE_SPEECH`) si le service direct n'est pas disponible sur la ROM.
   - Option de lecture vocale des réponses (`TextToSpeech`) activable dans les paramètres.
3. **Application LocalLLM complète (interface sombre + Historique)** :
   - Panneau latéral **Historique** avec bouton **+ Nouveau**, sauvegarde locale automatique des discussions et compteur de messages.
   - Client compatible **Ollama** (`/api/chat` en streaming, détection auto des modèles via `/api/tags`) et serveurs locaux compatibles **OpenAI** (`/v1/chat/completions` : LM Studio, llama.cpp, LocalAI).

## Générer l'APK
1. Décompressez cette archive et ouvrez le dossier `localllm2-voice-v2` dans **Android Studio**.
2. Laissez la synchronisation Gradle se terminer.
3. Menu **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
4. Récupérez `app-debug.apk` dans `app/build/outputs/apk/debug/` et installez-le sur votre Xiaomi.
