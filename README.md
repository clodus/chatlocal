# LocalOllama Android v2.0 (100% Hors-Ligne)

Application Android Kotlin + Jetpack Compose + MediaPipe GenAI permettant d'exécuter un LLM localement sans aucune connexion Internet.

## Nouveautés de la v2.0
- **Historique complet des conversations (SQLite)** : Tiroir latéral gauche (`☰`) pour créer, reprendre, renommer et supprimer vos discussions, avec restauration automatique du contexte LLM.
- **Bouton Stop immédiat** : Interrompt la génération à tout moment tout en conservant le début de réponse déjà rédigé.
- **Défilement automatique corrigé** : Suit en temps réel le bas de la bulle pendant que l'IA écrit (et se met en pause si vous faites glisser l'écran vers le haut, avec bouton flottant `↓`).
- **Analyse hors-ligne d'images et de documents (`+`)** :
  - **Images (`.jpg`, `.png`, `.webp`)** : OCR hors-ligne intégré (lecture de texte sur photo/capture d'écran) + détection visuelle de scène/objets, compatible même avec les modèles légers comme `Qwen2.5-0.5B`.
  - **Documents (`.pdf`, `.docx`, `.txt`, `.md`, `.csv`, `.json`, code)** : Extraction locale du texte et injection automatique dans le contexte du LLM.
