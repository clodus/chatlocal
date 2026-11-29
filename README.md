# LocalOllama Android v2.1 (100% Hors-Ligne)

Application Android Kotlin + Jetpack Compose + MediaPipe GenAI permettant d'exécuter un LLM localement sans aucune connexion Internet.

## Fonctionnalités incluses
- **Historique complet des conversations (SQLite)** : Menu latéral gauche (`☰`) pour créer, reprendre, renommer et supprimer vos discussions, avec restauration automatique du contexte LLM.
- **Bouton Stop immédiat (`■`)** : Interrompt instantanément la génération tout en conservant le début de réponse déjà rédigé.
- **Défilement automatique fluide** : Suit en temps réel le bas de la bulle pendant que l'IA écrit, et se met en pause si vous faites glisser l'écran vers le haut (avec bouton flottant `↓`).
- **Analyse hors-ligne d'images et de documents (`+`)** :
  - **Images (`.jpg`, `.png`, `.webp`)** : OCR hors-ligne intégré + détection visuelle de scène/objets, compatible même avec les modèles légers comme `Qwen2.5-0.5B`.
  - **Documents (`.pdf` texte ou scannés, `.docx`, `.txt`, `.md`, `.csv`, `.json`, code)** : Extraction locale du texte (avec fallback OCR sur les PDF scannés) et injection automatique dans le contexte du LLM.
