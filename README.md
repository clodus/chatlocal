# LocalLLM Vocal (`com.perso.localllm.vocal`) — Version corrigée (GitHub Actions & Android Studio)

Cette archive corrige l'erreur AAPT2 `:app:mergeDebugResources` (`Can not extract resource from com.android.aaptcompiler.ParsedResource`) ainsi que les références XML/Kotlin pour garantir une compilation directe jusqu'au bout sur **GitHub Actions** comme sur **Android Studio**.

## Correctifs inclus
1. **`app/src/main/res/values/strings.xml`** : échappement strict `\'` des 3 apostrophes qui faisaient échouer `mergeDebugResources` dans AAPT2.
2. **`app/src/main/res/layout/activity_main.xml`** : déclaration `@+id/bottomInputContainer` pour éviter toute erreur de référence avant déclaration lors de `processDebugResources`.
3. **`app/src/main/java/com/perso/localllm/vocal/MainActivity.kt`** : échappement propre des retours à la ligne `\n` dans les chaînes Kotlin pour `compileDebugKotlin`.
