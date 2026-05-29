package fr.esi.ct;

import jade.core.Agent;
import jade.core.AID;
import jade.core.behaviours.*;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.*;

/**
 * CTPlayerAgent — Agent joueur intelligent pour le jeu Colored Trails.
 *
 * DÉCISION INTELLIGENTE DE TRAHISON :
 * L'agent analyse plusieurs facteurs pour décider s'il trahit ou non une offre :
 *   1. Urgence personnelle  : est-il proche du but ? (proche = moins de raison de trahir)
 *   2. Réputation du partenaire : a-t-il lui-même trahi avant ?
 *   3. Valeur de l'échange : les jetons reçus sont-ils critiques pour sa route ?
 *   4. Rapport de force : a-t-il besoin des jetons promis ou les a-t-il déjà ?
 *   5. Historique personnel : a-t-il une dette de trahison envers cet agent ?
 *
 * Formule : betrayalScore = w1*urgency + w2*(1-myRep) + w3*tokenValue + w4*surplusRatio - w5*debtFactor
 * Si betrayalScore > BETRAY_THRESHOLD → trahison (partielle ou totale)
 *
 * TRAHISON PARTIELLE :
 * L'agent peut donner une fraction de ce qu'il avait promis.
 * La fraction est calculée de façon à maximiser son gain personnel.
 *
 * COEFFICIENT DE PARDON :
 * Après une trahison, l'agent peut "demander pardon" au RepManager
 * pour récupérer une partie de sa réputation, s'il a besoin de
 * reconstruire des alliances.
 */
public class CTPlayerAgent extends Agent {

    // ── État de l'agent ───────────────────────────────────────────────
    protected int row, col, goalRow, goalCol;
    protected final Map<String,Integer> inventory   = new LinkedHashMap<>();
    protected Map<String,Integer>       neededTokens = new LinkedHashMap<>();
    protected Map<String,Integer>       surplusTokens = new LinkedHashMap<>();

    protected volatile boolean gameOver       = false;
    protected volatile boolean moving         = false;
    protected int               distToGoal    = 999;
    protected int               totalTokens   = 0;
    protected int               stuckTurns    = 0;
    protected boolean           hasBetrayed   = false;
    protected String            lastBetrayed  = null;
    protected int               myTurn        = 0;

    // Track offers reçues et passées
    private final Map<String, OfferRecord> pendingOffers = new HashMap<>();
    private final List<String>             allAgents     = new ArrayList<>();

    // ── Paramètres de décision ────────────────────────────────────────
    private static final double BETRAY_THRESHOLD       = 0.55;
    private static final double REP_THRESHOLD          = 0.35;  // Seuil pour accepter/proposer
    private static final double FORGIVE_REP_THRESHOLD  = 0.25;  // Demander pardon si en dessous

    // ── AIDs fixes ────────────────────────────────────────────────────
    protected static final AID BOARD   = new AID("GameBoard",         AID.ISLOCALNAME);
    protected static final AID REP_MGR = new AID("ReputationManager", AID.ISLOCALNAME);

    // ── Enregistrement d'une offre ────────────────────────────────────
    record OfferRecord(String partner, Map<String,Integer> promised, Map<String,Integer> requested, long timestamp) {}

    // ═══════════════════════════════════════════════════════════════════
    @Override
    protected void setup() {
        Object[] args = getArguments();
        row     = toInt(args[0]); col     = toInt(args[1]);
        goalRow = toInt(args[2]); goalCol = toInt(args[3]);
        if (args.length > 4 && args[4] != null)
            parseInventory(args[4].toString(), inventory);
        // Liste des autres agents (passée en argument 5)
        if (args.length > 5 && args[5] != null) {
            for (String s : args[5].toString().split(","))
                if (!s.isBlank() && !s.equals(getLocalName())) allAgents.add(s.trim());
        }

        printAgentBanner();
        sendInit();

        // Comportements permanents
        addBehaviour(new GameOverListener());
        addBehaviour(new ProposalHandlerBehaviour());
        addBehaviour(new GossipListenerBehaviour());

        // Démarrage décalé pour laisser le temps aux autres agents de s'initialiser
        int myIndex = indexFromName();
        addBehaviour(new WakerBehaviour(this, 500L + myIndex * 800L) {
            protected void onWake() {
                if (!gameOver) {
                    moving = true;
                    addBehaviour(new MainCycleBehaviour());
                }
            }
        });
    }

    private int indexFromName() {
        String name = getLocalName();
        // Extrait l'index numérique si nom = "Player1", "Player2", etc.
        try {
            return Integer.parseInt(name.replaceAll("[^0-9]", "")) - 1;
        } catch (Exception e) {
            return name.hashCode() % 5;
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // COMPORTEMENT PRINCIPAL : cycle de jeu
    // ═══════════════════════════════════════════════════════════════════
    private class MainCycleBehaviour extends Behaviour {
        private int waitCount = 0;

        public void action() {
            if (gameOver) return;
            myTurn++;

            // Tentative de mouvement
            String moveResult = requestMove();
            if (moveResult == null) { block(200); return; }

            if (moveResult.startsWith("NOT_YOUR_TURN")) {
                waitCount++;
                if (waitCount > 30) { block(100); waitCount = 0; }
                block(150);
                return;
            }
            waitCount = 0;

            if (moveResult.startsWith("BLOCKED")) {
                stuckTurns++;
                System.out.printf("[%s] 🚫 BLOQUÉ (%d fois) inv=%s%n",
                        getLocalName(), stuckTurns, inventory);

                // Stratégie de déblocage : négocier
                if (stuckTurns == 1) {
                    addBehaviour(new NegotiationInitiatorBehaviour());
                }
                // Demander pardon si réputation trop basse
                checkAndRequestForgiveness();
                block(300);
            } else if (moveResult.startsWith("REACHED")) {
                int score = extractInt(moveResult, "score=");
                System.out.printf("[%s] 🏆 BUT ATTEINT! Score=%d%n", getLocalName(), score);
                moving = false;
            } else if (moveResult.startsWith("MOVED")) {
                stuckTurns = 0;
                row     = extractInt(moveResult, "row=");
                col     = extractInt(moveResult, "col=");
                distToGoal = extractInt(moveResult, "dist=");
                String color = extractStr(moveResult, "color=");
                if (color != null) {
                    inventory.merge(color, -1, Integer::sum);
                    if (inventory.getOrDefault(color, 0) <= 0) inventory.remove(color);
                }
                totalTokens = inventory.values().stream().mapToInt(Integer::intValue).sum();
                System.out.printf("[%s] ➡  (%d,%d) [%s] dist=%d inv=%s%n",
                        getLocalName(), row, col, color, distToGoal, inventory);

                // Si bloqué après mouvement, proposer une négociation
                if (distToGoal > 0 && isBlocked()) {
                    addBehaviour(new NegotiationInitiatorBehaviour());
                }
                block(100);
            }
        }

        public boolean done() { return gameOver; }
    }

    // ═══════════════════════════════════════════════════════════════════
    // NÉGOCIATION : l'agent initie une offre
    // ═══════════════════════════════════════════════════════════════════
    private class NegotiationInitiatorBehaviour extends OneShotBehaviour {
        public void action() {
            if (gameOver) return;

            Map<String,Integer> missing = computeMissingTokens();
            Map<String,Integer> surplus = computeSurplusTokens();

            if (missing.isEmpty()) {
                System.out.printf("[%s] 🔍 Pas besoin de négociation (pas de manque)%n", getLocalName());
                return;
            }

            // Trouver le meilleur partenaire selon réputation
            String bestPartner = null;
            double bestRep     = -1;
            String wantColor   = missing.keySet().iterator().next();
            int    wantQty     = missing.get(wantColor);

            for (String agent : allAgents) {
                double rep = queryReputation(agent);
                System.out.printf("[%s] 🔍 Réputation de %s = %.3f%n", getLocalName(), agent, rep);
                if (rep > bestRep && rep >= REP_THRESHOLD) {
                    bestRep     = rep;
                    bestPartner = agent;
                }
            }

            if (bestPartner == null) {
                System.out.printf("[%s] ❌ Aucun partenaire fiable (seuil %.2f) → pas d'offre%n",
                        getLocalName(), REP_THRESHOLD);
                return;
            }

            if (surplus.isEmpty()) {
                System.out.printf("[%s] ❌ Aucun surplus à offrir%n", getLocalName());
                return;
            }

            String offerColor = surplus.keySet().iterator().next();
            int    offerQty   = Math.min(surplus.get(offerColor), wantQty);

            System.out.printf("[%s] 📤 OFFRE → %s : donner=%s:%d recevoir=%s:%d (rep=%.3f)%n",
                    getLocalName(), bestPartner, offerColor, offerQty, wantColor, wantQty, bestRep);

            ACLMessage propose = new ACLMessage(ACLMessage.PROPOSE);
            propose.addReceiver(new AID(bestPartner, AID.ISLOCALNAME));
            propose.setContent(String.format("OFFER give=%s:%d get=%s:%d proposer=%s",
                    offerColor, offerQty, wantColor, wantQty, getLocalName()));
            send(propose);

            // Attendre la réponse
            MessageTemplate tmpl = MessageTemplate.or(
                    MessageTemplate.MatchPerformative(ACLMessage.ACCEPT_PROPOSAL),
                    MessageTemplate.MatchPerformative(ACLMessage.REJECT_PROPOSAL));
            ACLMessage response = blockingReceive(tmpl, 5000);

            if (response == null) {
                System.out.printf("[%s] ⏰ Pas de réponse de %s (timeout)%n", getLocalName(), bestPartner);
                return;
            }

            if (response.getPerformative() == ACLMessage.REJECT_PROPOSAL) {
                System.out.printf("[%s] ❌ %s a REJETÉ l'offre%n", getLocalName(), bestPartner);
                return;
            }

            System.out.printf("[%s] ✅ %s a ACCEPTÉ l'offre → phase de transfert%n",
                    getLocalName(), bestPartner);

            // Phase de transfert : je transfère ma part (je suis le proposant)
            // Décision de TRAHISON intelligente
            int actualGiven = decideActualTransfer(offerColor, offerQty, bestPartner, wantColor);
            executeTransfer(getLocalName(), bestPartner, offerColor, actualGiven);

            if (actualGiven > 0) {
                inventory.merge(offerColor, -actualGiven, Integer::sum);
                if (inventory.getOrDefault(offerColor, 0) <= 0) inventory.remove(offerColor);
            }

            // Attendre le transfert du partenaire
            MessageTemplate infTmpl = MessageTemplate.and(
                    MessageTemplate.MatchPerformative(ACLMessage.INFORM),
                    MessageTemplate.MatchSender(new AID(bestPartner, AID.ISLOCALNAME)));
            ACLMessage transferNotif = blockingReceive(infTmpl, 4000);

            int received = 0;
            if (transferNotif != null && transferNotif.getContent() != null) {
                String tc = transferNotif.getContent();
                received = extractQtyFromMap(tc, wantColor);
                if (received > 0) {
                    inventory.merge(wantColor, received, Integer::sum);
                    System.out.printf("[%s] 📥 Reçu %d×%s de %s%n",
                            getLocalName(), received, wantColor, bestPartner);
                }
            }

            // Rapporter au RepManager
            boolean partnerHonored = received >= wantQty;
            if (partnerHonored) {
                reportHonor(getLocalName(), bestPartner, received, wantQty);
            } else {
                reportBetrayal(getLocalName(), bestPartner, wantQty, received);
            }

            // Logguer ma propre décision de trahison
            if (actualGiven < offerQty) {
                System.out.printf("[%s] ⚠ J'AI TRAHI %s (promis %d, donné %d)%n",
                        getLocalName(), bestPartner, offerQty, actualGiven);
                hasBetrayed = true;
                lastBetrayed = bestPartner;
                // Le RepManager va pénaliser ma réputation côté bestPartner
            } else {
                System.out.printf("[%s] 🤝 J'ai honoré mon offre envers %s (%d/%d)%n",
                        getLocalName(), bestPartner, actualGiven, offerQty);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // DÉCISION INTELLIGENTE DE TRAHISON
    // ═══════════════════════════════════════════════════════════════════
    /**
     * Décide combien de jetons donner réellement (possiblement moins que promis).
     * Retourne la quantité réelle à donner.
     */
    protected int decideActualTransfer(String offerColor, int promised, String partner, String wantColor) {
        // ── Facteur 1 : urgence (plus je suis loin du but, plus je veux les jetons) ──
        double urgency = Math.min(1.0, distToGoal / 8.0); // normalisé

        // ── Facteur 2 : réputation du partenaire (si lui triche aussi, pourquoi pas moi) ──
        double partnerRep = queryReputation(partner);
        double trustFactor = 1.0 - partnerRep; // Plus il est peu fiable, plus je veux trahir

        // ── Facteur 3 : valeur des jetons offerts pour moi ──
        // Si je donne des jetons dont j'ai encore besoin, c'est coûteux
        int surplusOfColor = computeSurplusOf(offerColor);
        double tokenCostFactor = (surplusOfColor <= promised) ? 0.7 : 0.1; // Coûteux si peu de surplus

        // ── Facteur 4 : valeur des jetons reçus ──
        int missing = neededTokens.getOrDefault(wantColor, 0)
                    - inventory.getOrDefault(wantColor, 0);
        double tokenValueFactor = Math.min(1.0, (double) missing / Math.max(1, promised));

        // ── Facteur 5 : dette de trahison (si j'ai déjà trahi, risque de sanction) ──
        double debtFactor = hasBetrayed ? 0.30 : 0.0;

        // ── Score global de trahison ──
        double betrayalScore = 0.30 * urgency
                             + 0.20 * trustFactor
                             + 0.20 * tokenCostFactor
                             - 0.30 * tokenValueFactor  // Négatif: plus la valeur reçue est haute, moins je trahis
                             - 0.20 * debtFactor;

        System.out.printf("[%s] 🧠 Décision: urgency=%.2f trust=%.2f cost=%.2f value=%.2f debt=%.2f → betrayalScore=%.3f (seuil=%.2f)%n",
                getLocalName(), urgency, trustFactor, tokenCostFactor,
                tokenValueFactor, debtFactor, betrayalScore, BETRAY_THRESHOLD);

        if (betrayalScore <= BETRAY_THRESHOLD) {
            // Honorer l'offre
            return promised;
        }

        // Trahison : quelle fraction donner ?
        // Plus le score est élevé, moins on donne
        double giveFraction;
        if (betrayalScore > 0.80) {
            giveFraction = 0.0; // Trahison totale
        } else if (betrayalScore > 0.70) {
            giveFraction = 0.25; // Donner 25%
        } else {
            giveFraction = 0.50; // Donner 50%
        }

        int actualGiven = (int) Math.floor(promised * giveFraction);
        System.out.printf("[%s] 🔴 TRAHISON DÉCIDÉE : fraction=%.2f promis=%d donné=%d%n",
                getLocalName(), giveFraction, promised, actualGiven);
        return actualGiven;
    }

    // ═══════════════════════════════════════════════════════════════════
    // RÉCEPTION D'OFFRES (rôle partenaire)
    // ═══════════════════════════════════════════════════════════════════
    private class ProposalHandlerBehaviour extends CyclicBehaviour {
        public void action() {
            if (gameOver) return;
            ACLMessage msg = receive(MessageTemplate.MatchPerformative(ACLMessage.PROPOSE));
            if (msg == null) { block(); return; }

            String content  = msg.getContent();
            String proposer = msg.getSender().getLocalName();

            System.out.printf("[%s] 📨 OFFRE reçue de %s : %s%n",
                    getLocalName(), proposer, content);

            String giveColor = extractStr(content, "give=");
            int    giveQty   = extractQtyFromToken(content, "give=");
            String getColor  = extractStr(content, "get=");
            int    getQty    = extractQtyFromToken(content, "get=");

            if (giveColor == null || getColor == null || giveQty <= 0 || getQty <= 0) {
                sendReply(msg, ACLMessage.REJECT_PROPOSAL, "MALFORMED");
                return;
            }

            // Vérifier la réputation du proposant
            double propRep = queryReputation(proposer);
            System.out.printf("[%s] 🔍 Réputation de %s = %.3f (seuil %.3f)%n",
                    getLocalName(), proposer, propRep, REP_THRESHOLD);

            if (propRep < REP_THRESHOLD) {
                System.out.printf("[%s] ❌ REJET : réputation de %s trop basse (%.3f < %.3f)%n",
                        getLocalName(), proposer, propRep, REP_THRESHOLD);
                sendReply(msg, ACLMessage.REJECT_PROPOSAL, "REP_TOO_LOW rep=" + propRep);
                return;
            }

            // Vérifier si l'offre est intéressante pour moi
            boolean isInteresting = evaluateOffer(giveColor, giveQty, getColor, getQty);
            if (!isInteresting) {
                System.out.printf("[%s] ❌ REJET : offre non avantageuse%n", getLocalName());
                sendReply(msg, ACLMessage.REJECT_PROPOSAL, "NOT_INTERESTING");
                return;
            }

            // Accepter l'offre
            System.out.printf("[%s] ✅ ACCEPTE l'offre de %s%n", getLocalName(), proposer);
            sendReply(msg, ACLMessage.ACCEPT_PROPOSAL,
                    "ACCEPTED give=" + giveColor + ":" + giveQty + " get=" + getColor + ":" + getQty);

            // Enregistrer l'offre pour le suivi
            Map<String,Integer> promised = new LinkedHashMap<>();
            promised.put(getColor, getQty);
            Map<String,Integer> requested = new LinkedHashMap<>();
            requested.put(giveColor, giveQty);
            pendingOffers.put(proposer, new OfferRecord(proposer, promised, requested, System.currentTimeMillis()));

            // Attendre que le proposant transfère d'abord
            MessageTemplate boardTmpl = MessageTemplate.and(
                    MessageTemplate.MatchPerformative(ACLMessage.INFORM),
                    MessageTemplate.MatchSender(BOARD));
            ACLMessage boardTransfer = blockingReceive(boardTmpl, 4000);

            int receivedFromProposer = 0;
            if (boardTransfer != null && boardTransfer.getContent() != null) {
                String btc = boardTransfer.getContent();
                if (btc.startsWith("TRANSFER_OK")) {
                    receivedFromProposer = extractQtyFromMap(btc, giveColor);
                    if (receivedFromProposer > 0) {
                        inventory.merge(giveColor, receivedFromProposer, Integer::sum);
                        System.out.printf("[%s] 📥 Reçu %d×%s de %s (board)%n",
                                getLocalName(), receivedFromProposer, giveColor, proposer);
                    }
                }
            }

            // Ma part : décision intelligente de trahison
            int actualGiven = decideActualTransfer(getColor, getQty, proposer, giveColor);
            executeTransfer(getLocalName(), proposer, getColor, actualGiven);

            // Notifier le proposant
            ACLMessage notif = new ACLMessage(ACLMessage.INFORM);
            notif.addReceiver(new AID(proposer, AID.ISLOCALNAME));
            notif.setContent(String.format("TRANSFER_NOTIF color=%s qty=%d from=%s",
                    getColor, actualGiven, getLocalName()));
            send(notif);

            if (actualGiven > 0) {
                inventory.merge(getColor, -actualGiven, Integer::sum);
                if (inventory.getOrDefault(getColor, 0) <= 0) inventory.remove(getColor);
            }

            // Rapporter ma perception au RepManager
            if (receivedFromProposer >= giveQty) {
                reportHonor(getLocalName(), proposer, receivedFromProposer, giveQty);
            } else {
                reportBetrayal(getLocalName(), proposer, giveQty, receivedFromProposer);
            }

            // Logguer ma propre décision
            if (actualGiven < getQty) {
                System.out.printf("[%s] ⚠ J'AI TRAHI %s en phase transfert (promis %d donné %d)%n",
                        getLocalName(), proposer, getQty, actualGiven);
                hasBetrayed = true;
            } else {
                System.out.printf("[%s] 🤝 Transfert honoré envers %s%n", getLocalName(), proposer);
            }

            // Rapport de ma trahison éventuelle au RepManager (le proposant va aussi rapporter)
            // Ce mécanisme est géré par les deux côtés dans REPORT_BETRAYAL
        }

        private boolean evaluateOffer(String giveColor, int giveQty, String getColor, int getQty) {
            // Ce que je reçois : giveColor (venant du proposant)
            int need = neededTokens.getOrDefault(giveColor, 0)
                     - inventory.getOrDefault(giveColor, 0);
            boolean useful = need > 0;

            // Ce que je donne : getColor
            int myGetSurplus = computeSurplusOf(getColor);
            boolean affordable = myGetSurplus >= getQty;

            return useful || affordable; // Accepter si c'est utile OU si je peux me le permettre
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // ÉCOUTE DES GOSSIPS
    // ═══════════════════════════════════════════════════════════════════
    private class GossipListenerBehaviour extends CyclicBehaviour {
        public void action() {
            if (gameOver) return;
            MessageTemplate tmpl = MessageTemplate.and(
                    MessageTemplate.MatchPerformative(ACLMessage.INFORM),
                    new MessageTemplate(m -> m.getContent() != null
                            && m.getContent().startsWith("GOSSIP_INFO")));
            ACLMessage msg = receive(tmpl);
            if (msg == null) { block(); return; }
            String content = msg.getContent();
            String about   = extractStr(content, "about=");
            double score   = extractDouble(content, "score=");
            String source  = extractStr(content, "source=");
            if (about != null) {
                System.out.printf("[%s] 🗣 Gossip reçu de %s : %s a un score %.3f%n",
                        getLocalName(), source, about, score);
                // Transmettre au RepManager (gossip indirect)
                ACLMessage gossip = new ACLMessage(ACLMessage.REQUEST);
                gossip.addReceiver(REP_MGR);
                gossip.setContent(String.format("GOSSIP sender=%s about=%s score=%.3f",
                        getLocalName(), about, score));
                send(gossip);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // GAME OVER
    // ═══════════════════════════════════════════════════════════════════
    private class GameOverListener extends CyclicBehaviour {
        public void action() {
            MessageTemplate tmpl = new MessageTemplate(m ->
                    m.getContent() != null && m.getContent().startsWith("GAME_OVER"));
            ACLMessage msg = receive(tmpl);
            if (msg != null) {
                gameOver = true;
                moving   = false;
                String content = msg.getContent();
                String winner  = extractStr(content, "winner=");
                int    score   = extractInt(content, "myScore=");
                boolean reached = content.contains("reached=true");
                System.out.printf("\n[%s] 🎮 FIN DE PARTIE — winner=%s myScore=%d reached=%b%n",
                        getLocalName(), winner, score, reached);
            } else block();
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // COMMUNICATION AVEC LE GAME BOARD
    // ═══════════════════════════════════════════════════════════════════
    protected void sendInit() {
        ACLMessage msg = new ACLMessage(ACLMessage.REQUEST);
        msg.addReceiver(BOARD);
        msg.setContent("INIT " + getLocalName() + " " + row + " " + col + " "
                + goalRow + " " + goalCol + " " + inventoryToString());
        send(msg);

        MessageTemplate tmpl = MessageTemplate.and(
                MessageTemplate.MatchSender(BOARD),
                MessageTemplate.MatchPerformative(ACLMessage.INFORM));
        ACLMessage reply = blockingReceive(tmpl, 5000);
        if (reply != null && reply.getContent().startsWith("INIT_OK")) {
            neededTokens  = parseMapFromMsg(reply.getContent(), "needed=");
            surplusTokens = parseMapFromMsg(reply.getContent(), "surplus=");
            distToGoal    = extractInt(reply.getContent(), "dist=");
        }
        totalTokens = inventory.values().stream().mapToInt(Integer::intValue).sum();
        System.out.printf("[%s] 📋 Initialisé — needed=%s surplus=%s dist=%d inv=%s%n",
                getLocalName(), neededTokens, surplusTokens, distToGoal, inventory);
    }

    protected String requestMove() {
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.addReceiver(BOARD);
        req.setContent("MOVE " + getLocalName());
        send(req);
        MessageTemplate tmpl = MessageTemplate.and(
                MessageTemplate.MatchSender(BOARD),
                MessageTemplate.MatchPerformative(ACLMessage.INFORM));
        ACLMessage reply = blockingReceive(tmpl, 1000);
        return reply != null ? reply.getContent() : null;
    }

    protected void executeTransfer(String from, String to, String color, int qty) {
        if (qty <= 0) return;
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.addReceiver(BOARD);
        req.setContent("TRANSFER " + from + " " + to + " " + color + ":" + qty);
        send(req);
        MessageTemplate tmpl = MessageTemplate.and(
                MessageTemplate.MatchSender(BOARD),
                MessageTemplate.MatchPerformative(ACLMessage.INFORM));
        blockingReceive(tmpl, 3000); // Attendre confirmation board
    }

    // ═══════════════════════════════════════════════════════════════════
    // COMMUNICATION AVEC LE REPUTATION MANAGER
    // ═══════════════════════════════════════════════════════════════════
    protected double queryReputation(String target) {
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.addReceiver(REP_MGR);
        req.setContent("GET_REPUTATION observer=" + getLocalName() + " target=" + target);
        send(req);
        MessageTemplate tmpl = MessageTemplate.and(
                MessageTemplate.MatchSender(REP_MGR),
                MessageTemplate.MatchPerformative(ACLMessage.INFORM));
        ACLMessage reply = blockingReceive(tmpl, 3000);
        if (reply != null && reply.getContent().startsWith("REP_RESPONSE"))
            return extractDouble(reply.getContent(), "score=");
        return 0.5;
    }

    protected void reportBetrayal(String reporter, String betrayer, int promised, int given) {
        System.out.printf("[%s] 📢 Signale trahison : %s a promis %d donné %d%n",
                getLocalName(), betrayer, promised, given);
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.addReceiver(REP_MGR);
        req.setContent(String.format("REPORT_BETRAYAL reporter=%s betrayer=%s promised=%d given=%d",
                reporter, betrayer, promised, given));
        send(req);
        // Diffuser le gossip aux autres agents
        for (String agent : allAgents) {
            if (agent.equals(reporter) || agent.equals(betrayer)) continue;
            ACLMessage gossip = new ACLMessage(ACLMessage.INFORM);
            gossip.addReceiver(new AID(agent, AID.ISLOCALNAME));
            double gossipScore = 0.35 - (1.0 - (double)given/Math.max(1,promised)) * 0.20;
            gossip.setContent(String.format("GOSSIP_INFO about=%s score=%.3f source=%s",
                    betrayer, gossipScore, reporter));
            send(gossip);
        }
        // Attendre réponse RepManager (async ok)
        MessageTemplate tmpl = MessageTemplate.and(
                MessageTemplate.MatchSender(REP_MGR),
                MessageTemplate.MatchPerformative(ACLMessage.INFORM));
        blockingReceive(tmpl, 2000);
    }

    protected void reportHonor(String reporter, String honored, int amount, int promised) {
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.addReceiver(REP_MGR);
        req.setContent(String.format("REPORT_HONOR reporter=%s honored=%s amount=%d promised=%d",
                reporter, honored, amount, promised));
        send(req);
        MessageTemplate tmpl = MessageTemplate.and(
                MessageTemplate.MatchSender(REP_MGR),
                MessageTemplate.MatchPerformative(ACLMessage.INFORM));
        blockingReceive(tmpl, 2000);
    }

    protected void checkAndRequestForgiveness() {
        for (String agent : allAgents) {
            double myRepByAgent = queryReputation(agent);
            if (myRepByAgent < FORGIVE_REP_THRESHOLD) {
                System.out.printf("[%s] 🙏 Demande de pardon auprès de %s (rep=%.3f)%n",
                        getLocalName(), agent, myRepByAgent);
                ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
                req.addReceiver(REP_MGR);
                req.setContent("REQUEST_FORGIVENESS agent=" + agent + " target=" + getLocalName());
                send(req);
                MessageTemplate tmpl = MessageTemplate.and(
                        MessageTemplate.MatchSender(REP_MGR),
                        MessageTemplate.MatchPerformative(ACLMessage.INFORM));
                blockingReceive(tmpl, 2000);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // HELPERS DE CALCUL
    // ═══════════════════════════════════════════════════════════════════
    protected boolean isBlocked() {
        for (Map.Entry<String,Integer> e : neededTokens.entrySet())
            if (inventory.getOrDefault(e.getKey(), 0) < e.getValue()) return true;
        return false;
    }

    protected Map<String,Integer> computeMissingTokens() {
        Map<String,Integer> missing = new LinkedHashMap<>();
        for (Map.Entry<String,Integer> e : neededTokens.entrySet()) {
            int diff = e.getValue() - inventory.getOrDefault(e.getKey(), 0);
            if (diff > 0) missing.put(e.getKey(), diff);
        }
        return missing;
    }

    protected Map<String,Integer> computeSurplusTokens() {
        Map<String,Integer> surplus = new LinkedHashMap<>();
        for (Map.Entry<String,Integer> e : inventory.entrySet()) {
            int needed = neededTokens.getOrDefault(e.getKey(), 0);
            int extra  = e.getValue() - needed;
            if (extra > 0) surplus.put(e.getKey(), extra);
        }
        return surplus;
    }

    protected int computeSurplusOf(String color) {
        int have   = inventory.getOrDefault(color, 0);
        int needed = neededTokens.getOrDefault(color, 0);
        return Math.max(0, have - needed);
    }

    // ═══════════════════════════════════════════════════════════════════
    // HELPERS DE PARSING
    // ═══════════════════════════════════════════════════════════════════
    protected void parseInventory(String s, Map<String,Integer> map) {
        if (s == null || s.isBlank()) return;
        for (String token : s.split(",")) {
            String[] kv = token.trim().split(":");
            if (kv.length == 2) {
                try { map.put(kv[0].trim(), Integer.parseInt(kv[1].trim())); }
                catch (NumberFormatException e) {}
            }
        }
    }

    protected String inventoryToString() {
        StringBuilder sb = new StringBuilder();
        inventory.forEach((k,v) -> {
            if (v > 0) { if (sb.length() > 0) sb.append(","); sb.append(k).append(":").append(v); }
        });
        return sb.toString();
    }

    protected Map<String,Integer> parseMapFromMsg(String s, String key) {
        Map<String,Integer> res = new LinkedHashMap<>();
        int idx = s.indexOf(key);
        if (idx < 0) return res;
        String rest = s.substring(idx + key.length());
        if (rest.startsWith("{")) {
            int end = rest.indexOf("}");
            if (end > 0) {
                for (String part : rest.substring(1, end).split(",")) {
                    String[] kv = part.trim().split("=");
                    if (kv.length == 2) {
                        try { res.put(kv[0].trim(), Integer.parseInt(kv[1].trim())); }
                        catch (NumberFormatException ignored) {}
                    }
                }
            }
        }
        return res;
    }

    protected int extractInt(String s, String key) {
        int idx = s.indexOf(key);
        if (idx < 0) return 0;
        String rest = s.substring(idx + key.length());
        StringBuilder sb = new StringBuilder();
        for (char c : rest.toCharArray()) {
            if (Character.isDigit(c) || (sb.length() == 0 && c == '-')) sb.append(c);
            else if (sb.length() > 0) break;
        }
        try { return Integer.parseInt(sb.toString()); } catch (Exception e) { return 0; }
    }

    protected double extractDouble(String s, String key) {
        int idx = s.indexOf(key);
        if (idx < 0) return 0.5;
        String rest = s.substring(idx + key.length());
        StringBuilder sb = new StringBuilder();
        for (char c : rest.toCharArray()) {
            if (Character.isDigit(c) || c == '.' || (sb.length() == 0 && c == '-')) sb.append(c);
            else if (sb.length() > 0) break;
        }
        try { return Double.parseDouble(sb.toString()); } catch (Exception e) { return 0.5; }
    }

    protected String extractStr(String s, String key) {
        int idx = s.indexOf(key);
        if (idx < 0) return null;
        String rest = s.substring(idx + key.length());
        StringBuilder sb = new StringBuilder();
        for (char c : rest.toCharArray()) {
            if (c == ' ' || c == '\n' || c == ':' || c == ';') { if (sb.length() > 0) break; }
            else sb.append(c);
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    protected int extractQtyFromToken(String s, String key) {
        // Ex: "give=green:2" → 2
        int idx = s.indexOf(key);
        if (idx < 0) return 0;
        String rest = s.substring(idx + key.length());
        int colon = rest.indexOf(':');
        if (colon < 0) return 0;
        String after = rest.substring(colon + 1);
        StringBuilder sb = new StringBuilder();
        for (char c : after.toCharArray()) {
            if (Character.isDigit(c)) sb.append(c);
            else if (sb.length() > 0) break;
        }
        try { return Integer.parseInt(sb.toString()); } catch (Exception e) { return 0; }
    }

    protected int extractQtyFromMap(String s, String color) {
        // Ex: "actual={green=2,yellow=1}" → 2 pour green
        int idx = s.indexOf(color + "=");
        if (idx < 0) return 0;
        return extractInt(s.substring(idx + color.length()), "=");
    }

    protected void sendReply(ACLMessage original, int performative, String content) {
        ACLMessage reply = original.createReply();
        reply.setPerformative(performative);
        reply.setContent(content);
        send(reply);
    }

    protected int toInt(Object o) {
        if (o instanceof Integer) return (Integer) o;
        try { return Integer.parseInt(o.toString()); } catch (Exception e) { return 0; }
    }

    private void printAgentBanner() {
        System.out.printf("\n[%s] ✨ Agent initialisé — pos=(%d,%d) goal=(%d,%d) inv=%s partenaires=%s%n",
                getLocalName(), row, col, goalRow, goalCol, inventory, allAgents);
    }
}
