#!/bin/bash
# ╔══════════════════════════════════════════════════════════╗
# ║   Colored Trails — Script de compilation et lancement   ║
# ╚══════════════════════════════════════════════════════════╝

set -e

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
SRC_DIR="$PROJECT_DIR/src"
OUT_DIR="$PROJECT_DIR/out"
LIB_DIR="$PROJECT_DIR/lib"
JADE_JAR="$LIB_DIR/jade.jar"
MAIN_CLASS="fr.esi.ct.MainScenario"

# ── Couleurs terminal ─────────────────────────────────────────
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
CYAN='\033[0;36m'
NC='\033[0m' # No Color

echo -e "${CYAN}"
echo "╔═══════════════════════════════════════════════╗"
echo "║    COLORED TRAILS — BUILD & RUN               ║"
echo "╚═══════════════════════════════════════════════╝"
echo -e "${NC}"

# ── Vérification de JADE ─────────────────────────────────────
if [ ! -f "$JADE_JAR" ]; then
    echo -e "${RED}❌ JADE introuvable : $JADE_JAR${NC}"
    echo ""
    echo "📥 Téléchargement de JADE..."
    mkdir -p "$LIB_DIR"
    # Tentative de téléchargement depuis SourceForge
    if command -v wget &>/dev/null; then
        wget -q --show-progress -O "$JADE_JAR" \
            "https://sourceforge.net/projects/jade/files/jade/4.5.0/JADE-bin-4.5.0.zip/download" \
            2>/dev/null || true
    fi
    if [ ! -f "$JADE_JAR" ]; then
        echo -e "${YELLOW}⚠  Impossible de télécharger JADE automatiquement.${NC}"
        echo ""
        echo "  Veuillez :"
        echo "  1. Télécharger JADE depuis http://jade.tilab.com/"
        echo "  2. Copier jade.jar dans : $LIB_DIR/"
        echo "  3. Relancer ce script."
        exit 1
    fi
fi

echo -e "${GREEN}✅ JADE trouvé : $JADE_JAR${NC}"

# ── Compilation ───────────────────────────────────────────────
echo -e "\n${CYAN}🔨 Compilation...${NC}"
mkdir -p "$OUT_DIR"

find "$SRC_DIR" -name "*.java" > /tmp/ct_sources.txt
javac -cp "$JADE_JAR" \
      -d "$OUT_DIR" \
      --source 16 \
      @/tmp/ct_sources.txt 2>&1

if [ $? -ne 0 ]; then
    echo -e "${RED}❌ Erreur de compilation.${NC}"
    exit 1
fi
echo -e "${GREEN}✅ Compilation réussie.${NC}"

# ── Lancement ────────────────────────────────────────────────
echo -e "\n${CYAN}🚀 Lancement du jeu...${NC}\n"

java -cp "$OUT_DIR:$JADE_JAR" \
     -Xss2m \
     "$MAIN_CLASS"
