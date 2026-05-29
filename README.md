<<<<<<< HEAD
# Colored Trails — Système Multi-Agents (JADE)

## Prérequis

- Java 16 ou supérieur
- VSCode avec l'extension **"Extension Pack for Java"** (Microsoft)
- `jade.jar` placé dans le dossier `lib/`

## 📥 Obtenir jade.jar

1. Aller sur : https://jade.tilab.com/download/jade/
2. Télécharger **JADE 4.5.0 (binary)**
3. Dézipper l'archive
4. Copier `jade.jar` dans le dossier `lib/` de ce projet

---

## 🚀 Lancer le projet dans VSCode

### Méthode 1 — Terminal intégré (recommandée)

```bash
# Étape 1 : Compiler
javac -cp lib/jade.jar -d out --source 16 -encoding UTF-8 \
  src/fr/esi/ct/ReputationManagerAgent.java \
  src/fr/esi/ct/GameBoardAgent.java \
  src/fr/esi/ct/CTPlayerAgent.java \
  src/fr/esi/ct/MainScenario.java

# Étape 2 : Lancer
java -cp "out:lib/jade.jar" -Xss2m -Dfile.encoding=UTF-8 fr.esi.ct.MainScenario
```

> Sur **Windows**, remplacer `:` par `;` dans le classpath :
> ```
> java -cp "out;lib/jade.jar" -Xss2m fr.esi.ct.MainScenario
> ```

### Méthode 2 — Tasks VSCode

1. `Ctrl+Shift+P` → **"Tasks: Run Task"**
2. Choisir **"2 - Lancer le jeu"** (compile et lance automatiquement)

### Méthode 3 — Bouton Run VSCode

1. Ouvrir `MainScenario.java`
2. Cliquer le bouton ▶ **Run** en haut à droite

---

## 🎮 Règles du jeu

| Élément | Description |
|---------|-------------|
| Grille  | 5 lignes × 7 colonnes, cases colorées |
| Mouvement | Consomme 1 jeton de la couleur de la case |
| Négociation | Les agents peuvent s'échanger des jetons |
| Trahison | Un agent peut ne pas honorer son offre |
| Réputation | Gérée par le `ReputationManagerAgent` |
| Score | +100 but atteint, +5/jeton restant, -10/case manquante |

---

## 🔧 Corrections apportées

### Problème 1 : `[RepMgr] ⚠ Commande inconnue: UNKNOWN_CMD`

**Cause** : Les messages reçus contenaient parfois des espaces ou sauts de ligne
en début de contenu, ce qui empêchait le `startsWith(...)` de reconnaître la commande.
Le `GameBoardAgent` répondait `UNKNOWN_CMD` à des commandes valides mal parsées,
et cette réponse était parfois reçue par d'autres agents.

**Correction** : Ajout de `content = content.trim()` dans `handleMessage()`
des deux agents (`ReputationManagerAgent` et `GameBoardAgent`).

### Problème 2 : Import JADE introuvable dans VSCode

**Cause** : VSCode ne détecte pas automatiquement les JARs dans `lib/`
sans configuration explicite.

**Correction** : Ajout de `.vscode/settings.json` avec :
```json
"java.project.referencedLibraries": ["lib/**/*.jar"]
```
Cela suffit pour que VSCode (via le Language Server Java) trouve `jade.jar`.

---

## 📁 Structure du projet

```
ct_final/
├── .vscode/
│   ├── settings.json    ← Classpath VSCode (jade.jar)
│   ├── tasks.json       ← Tâches compile/run
│   └── launch.json      ← Configuration de débogage
├── lib/
│   └── jade.jar         ← À placer ici manuellement
├── src/fr/esi/ct/
│   ├── MainScenario.java
│   ├── GameBoardAgent.java
│   ├── CTPlayerAgent.java
│   └── ReputationManagerAgent.java
├── out/                 ← Généré à la compilation
├── build.xml            ← Build Ant (alternatif)
└── run.sh               ← Script Bash (alternatif)
```
=======
# multi-agent
>>>>>>> 234b505ec6fe6afe0cd8c60f88e1e7c750e72e06
