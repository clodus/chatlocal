# LocalLLM Vocal (`com.perso.localllm.vocal`) — Configuration Dépôt Public

Ce projet est configuré pour un **dépôt GitHub public** :
- Aucune clé `.keystore` n'est présente dans le code source (bloquée par `.gitignore`).
- Le fichier `app/build.gradle.kts` incrémente automatiquement `versionCode` (`100 + GITHUB_RUN_NUMBER`) et signe l'APK avec `app/debug.keystore` généré à la volée par GitHub Actions depuis le secret `KEYSTORE_BASE64`.
