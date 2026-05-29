package fr.esi.ct;

import jade.core.Runtime;
import jade.core.Profile;
import jade.core.ProfileImpl;
import jade.wrapper.AgentContainer;
import jade.wrapper.AgentController;
import jade.wrapper.StaleProxyException;

import java.util.*;

/**
 * MainScenario — Point d'entrée dynamique du jeu Colored Trails.
 *
 * L'utilisateur configure :
 *   - Le nombre d'agents (2 à 6)
 *   - Le mode : automatique (inventaires générés) ou manuel (saisi case par case)
 *
 * Architecture des agents créés :
 *   - 1 × ReputationManagerAgent
 *   - 1 × GameBoardAgent
 *   - N × CTPlayerAgent (joueurs intelligents)
 */
public class MainScenario {

    // Couleurs disponibles dans la grille
    private static final String[] COLORS = {"green", "yellow", "purple", "teal", "gray"};

    // Configurations prédéfinies selon le nombre de joueurs
    // Format : {row, col, goalRow, goalCol}
    private static final int[][][] PRESET_POSITIONS = {
        {},    // 0 joueurs (inutilisé)
        {},    // 1 joueur  (inutilisé)
        {      // 2 joueurs
            {4, 0, 0, 6},  // Player1 : coin bas-gauche → coin haut-droit
            {0, 0, 4, 6},  // Player2 : coin haut-gauche → coin bas-droit
        },
        {      // 3 joueurs
            {4, 0, 0, 6},  // Player1
            {0, 0, 4, 6},  // Player2
            {4, 6, 0, 0},  // Player3
        },
        {      // 4 joueurs
            {4, 0, 0, 6},  // Player1
            {0, 0, 4, 6},  // Player2
            {4, 6, 0, 0},  // Player3
            {0, 6, 4, 0},  // Player4
        },
        {      // 5 joueurs
            {4, 0, 0, 6},
            {0, 0, 4, 6},
            {4, 6, 0, 0},
            {0, 6, 4, 0},
            {2, 0, 2, 6},
        },
        {      // 6 joueurs
            {4, 0, 0, 6},
            {0, 0, 4, 6},
            {4, 6, 0, 0},
            {0, 6, 4, 0},
            {2, 0, 2, 6},
            {0, 3, 4, 3},
        },
    };

    // Inventaires prédéfinis pour varier les scénarios (victoire, blocage, négociation)
    private static final String[] PRESET_INVENTORIES = {
        "green:2,yellow:1",                    // Player1 : presque suffisant
        "purple:1,green:1,teal:1",             // Player2 : diversifié
        "yellow:2,purple:1",                   // Player3
        "green:1,gray:1,teal:1",               // Player4
        "green:3,yellow:2",                    // Player5
        "purple:2,green:1,yellow:1",           // Player6
    };

    public static void main(String[] args) throws Exception {
        printBanner();

        Scanner scanner = new Scanner(System.in);
        int numPlayers = askNumPlayers(scanner);
        boolean manualMode = askMode(scanner);

        System.out.println("\n🚀 Démarrage de la plateforme JADE...\n");

        Runtime rt     = Runtime.instance();
        Profile p      = new ProfileImpl();
        AgentContainer mc = rt.createMainContainer(p);

        // ── 1. ReputationManager ──────────────────────────────────────
        AgentController repMgr = mc.createNewAgent(
                "ReputationManager", "fr.esi.ct.ReputationManagerAgent", new Object[]{});
        repMgr.start();

        // ── 2. GameBoard ──────────────────────────────────────────────
        AgentController board = mc.createNewAgent(
                "GameBoard", "fr.esi.ct.GameBoardAgent", new Object[]{});
        board.start();

        Thread.sleep(600); // Laisser les agents de service démarrer

        // ── 3. Construction de la liste des noms d'agents ─────────────
        List<String> agentNames = new ArrayList<>();
        for (int i = 1; i <= numPlayers; i++) agentNames.add("Player" + i);
        String allAgentsList = String.join(",", agentNames);

        // ── 4. Configuration des joueurs ──────────────────────────────
        List<Object[]> playerConfigs = new ArrayList<>();
        if (manualMode) {
            playerConfigs = askManualConfig(scanner, numPlayers);
        } else {
            playerConfigs = generateAutoConfig(numPlayers);
        }

        // ── 5. Créer et démarrer les agents joueurs ───────────────────
        System.out.println("\n📋 CONFIGURATION FINALE :");
        System.out.println("══════════════════════════════════════════════");
        System.out.printf("%-12s %-10s %-10s %-20s%n", "Agent", "Départ", "But", "Inventaire");
        System.out.println("──────────────────────────────────────────────");

        List<AgentController> playerControllers = new ArrayList<>();
        for (int i = 0; i < numPlayers; i++) {
            Object[] cfg = playerConfigs.get(i);
            String name = agentNames.get(i);
            int row = (int)cfg[0], col = (int)cfg[1], gr = (int)cfg[2], gc = (int)cfg[3];
            String inv = (String)cfg[4];

            System.out.printf("%-12s (%d,%d)→(%d,%d)  inv: %s%n", name, row, col, gr, gc, inv);

            AgentController ac = mc.createNewAgent(name, "fr.esi.ct.CTPlayerAgent",
                    new Object[]{row, col, gr, gc, inv, allAgentsList});
            playerControllers.add(ac);
        }
        System.out.println("══════════════════════════════════════════════\n");

        // Démarrage des agents avec petit délai
        for (AgentController ac : playerControllers) {
            ac.start();
            Thread.sleep(150);
        }

        printObserverGuide(numPlayers);
    }

    // ─────────────────────────────────────────────────────────────────
    // Interaction utilisateur
    // ─────────────────────────────────────────────────────────────────
    private static int askNumPlayers(Scanner scanner) {
        System.out.println("┌─────────────────────────────────────────┐");
        System.out.println("│       JEU COLORED TRAILS — JADE         │");
        System.out.println("│         Système Multi-Agents            │");
        System.out.println("└─────────────────────────────────────────┘\n");
        int n = 0;
        while (n < 2 || n > 6) {
            System.out.print("🎮 Nombre de joueurs (2 à 6) : ");
            try {
                n = Integer.parseInt(scanner.nextLine().trim());
                if (n < 2 || n > 6) System.out.println("   ⚠ Veuillez entrer un nombre entre 2 et 6.");
            } catch (NumberFormatException e) {
                System.out.println("   ⚠ Entrée invalide.");
            }
        }
        System.out.printf("✅ %d joueurs sélectionnés.%n%n", n);
        return n;
    }

    private static boolean askMode(Scanner scanner) {
        System.out.println("Mode de configuration :");
        System.out.println("  [1] Automatique (positions et inventaires prédéfinis)");
        System.out.println("  [2] Manuel      (vous saisissez chaque paramètre)");
        System.out.print("Votre choix (1 ou 2) : ");
        String choice = scanner.nextLine().trim();
        return "2".equals(choice);
    }

    private static List<Object[]> generateAutoConfig(int numPlayers) {
        List<Object[]> configs = new ArrayList<>();
        for (int i = 0; i < numPlayers; i++) {
            int[] pos = PRESET_POSITIONS[numPlayers][i];
            String inv = (i < PRESET_INVENTORIES.length) ? PRESET_INVENTORIES[i] : "green:1,yellow:1";
            configs.add(new Object[]{pos[0], pos[1], pos[2], pos[3], inv});
        }
        return configs;
    }

    private static List<Object[]> askManualConfig(Scanner scanner, int numPlayers) {
        List<Object[]> configs = new ArrayList<>();
        System.out.println("\n📝 Configuration manuelle (grille 5 lignes [0-4] × 7 colonnes [0-6])");
        System.out.println("   Couleurs disponibles : green, yellow, purple, teal, gray");
        System.out.println("   Format inventaire : color:qty,color:qty  (ex: green:2,yellow:1)\n");

        for (int i = 0; i < numPlayers; i++) {
            System.out.printf("─── Player%d ───────────────────────────────%n", i + 1);
            int[] preset = (numPlayers < PRESET_POSITIONS.length && i < PRESET_POSITIONS[numPlayers].length)
                    ? PRESET_POSITIONS[numPlayers][i] : new int[]{0, 0, 4, 6};

            int row = askInt(scanner,
                    String.format("  Ligne de départ [0-4] (défaut=%d) : ", preset[0]), preset[0], 0, 4);
            int col = askInt(scanner,
                    String.format("  Colonne de départ [0-6] (défaut=%d) : ", preset[1]), preset[1], 0, 6);
            int gr  = askInt(scanner,
                    String.format("  Ligne du but [0-4] (défaut=%d) : ", preset[2]), preset[2], 0, 4);
            int gc  = askInt(scanner,
                    String.format("  Colonne du but [0-6] (défaut=%d) : ", preset[3]), preset[3], 0, 6);

            String defInv = (i < PRESET_INVENTORIES.length) ? PRESET_INVENTORIES[i] : "green:2,yellow:1";
            System.out.printf("  Inventaire (défaut=%s) : ", defInv);
            String invInput = scanner.nextLine().trim();
            String inv = invInput.isEmpty() ? defInv : invInput;

            configs.add(new Object[]{row, col, gr, gc, inv});
            System.out.println();
        }
        return configs;
    }

    private static int askInt(Scanner scanner, String prompt, int def, int min, int max) {
        System.out.print(prompt);
        String line = scanner.nextLine().trim();
        if (line.isEmpty()) return def;
        try {
            int v = Integer.parseInt(line);
            return Math.max(min, Math.min(max, v));
        } catch (Exception e) { return def; }
    }

    // ─────────────────────────────────────────────────────────────────
    // Bannières
    // ─────────────────────────────────────────────────────────────────
    private static void printBanner() {
        System.out.println();
        System.out.println("╔════════════════════════════════════════════════════════╗");
        System.out.println("║           COLORED TRAILS — SYSTÈME MULTI-AGENTS       ║");
        System.out.println("║       ESI — Projet Systèmes Multi-Agents               ║");
        System.out.println("╠════════════════════════════════════════════════════════╣");
        System.out.println("║  Règles du jeu :                                       ║");
        System.out.println("║  • Grille 7×5 avec cases colorées                     ║");
        System.out.println("║  • Chaque mouvement consomme 1 jeton de la couleur    ║");
        System.out.println("║  • Négociation possible entre agents                  ║");
        System.out.println("║  • Les agents peuvent trahir leurs offres              ║");
        System.out.println("║  • Réputation gérée différemment par victime/tiers    ║");
        System.out.println("║  • Coefficient de pardon pour réhabilitation           ║");
        System.out.println("║  Score : +100 but atteint, +5/jeton, -10/case manq.   ║");
        System.out.println("╚════════════════════════════════════════════════════════╝");
        System.out.println();
    }

    private static void printObserverGuide(int numPlayers) {
        System.out.println();
        System.out.println("╔═══════════════════════ GUIDE OBSERVATION ══════════════════════╗");
        System.out.println("║  Icônes dans les logs :                                         ║");
        System.out.println("║  ➡  Mouvement d'un agent                                       ║");
        System.out.println("║  🚫 Agent bloqué                                               ║");
        System.out.println("║  🏆 But atteint → victoire                                     ║");
        System.out.println("║  📤 Offre de négociation envoyée                               ║");
        System.out.println("║  📨 Offre de négociation reçue                                 ║");
        System.out.println("║  ✅ Offre acceptée                                             ║");
        System.out.println("║  ❌ Offre rejetée                                              ║");
        System.out.println("║  💱 Transfert de jetons                                        ║");
        System.out.println("║  🔴 Trahison décidée                                           ║");
        System.out.println("║  🟢 Honneur respecté                                           ║");
        System.out.println("║  📢 Signalement de trahison au RepManager                      ║");
        System.out.println("║  🗣  Gossip propagé entre agents                               ║");
        System.out.println("║  🕊  Demande de pardon (coefficient de pardon)                 ║");
        System.out.println("║  🧠 Décision intelligente de trahison (facteurs affichés)      ║");
        System.out.println("║  🔍 Consultation de réputation                                 ║");
        System.out.println("╚═════════════════════════════════════════════════════════════════╝");
        System.out.printf("  %d agents actifs — Simulation en cours...%n%n", numPlayers);
    }
}
