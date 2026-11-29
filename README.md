# LocalLLM Vocal (`com.perso.localllm.vocal`) — Modèle `.task` hors-ligne + Dictée vocale

Application Android 100 % hors-ligne basée sur **MediaPipe Tasks GenAI (`LlmInference`)** permettant de charger un modèle `.task` téléchargé sur votre smartphone, avec dictée vocale intégrée et historique des discussions.

## Points clés
- **Chargement local d'un fichier `.task`** : indiquez directement le chemin du fichier téléchargé sur le téléphone (ex. `/storage/emulated/0/Download/gemma-2b-it-gpu-int4.task`) ou sélectionnez-le via le bouton **Parcourir**. Aucun serveur externe requis.
- **Identifiant unique (`com.perso.localllm.vocal`)** : icônes adaptatives et multi-densités compatibles avec le lanceur Xiaomi (MIUI / HyperOS).
- **Dictée vocale intégrée** : bouton micro avec transcription en direct (`SpeechRecognizer`) + bascule automatique vers le dialogue vocal système (`RecognizerIntent`) + option de lecture vocale (`TextToSpeech`).
- **Dépôt GitHub public sécurisé** : montée de version automatique (`100 + GITHUB_RUN_NUMBER`) et signature via `app/debug.keystore` restauré à la volée depuis le secret GitHub `KEYSTORE_BASE64`.
