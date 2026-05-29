package fr.esi.ct;

import jade.core.Agent;
import jade.core.AID;
import jade.core.behaviours.CyclicBehaviour;
import jade.lang.acl.ACLMessage;

import java.util.*;

public class GameBoardAgent extends Agent {

    private static final AID REP_MGR = new AID("ReputationManager", AID.ISLOCALNAME);

    private final List<String> agentOrder = new ArrayList<>();
    private int currentTurn = 0;
    private boolean gameOver = false;

    private final Map<String, int[]> positions = new HashMap<>();
    private final Map<String, int[]> goals = new HashMap<>();

    @Override
    protected void setup() {

        System.out.println("\n╔════════════════════════════════════╗");
        System.out.println("║     GAME BOARD DÉMARRÉ             ║");
        System.out.println("╚════════════════════════════════════╝\n");

        addBehaviour(new CyclicBehaviour() {
            public void action() {
                ACLMessage msg = receive();
                if (msg == null) { block(); return; }

                handleMessage(msg);
            }
        });
    }

    private void handleMessage(ACLMessage msg) {

        if (gameOver) {
            silentReply(msg, "GAME_OVER");
            return;
        }

        String content = msg.getContent();
        if (content == null) return;

        content = content.trim();

        // ✅ ÉVITER BOUCLE D'ERREUR
        if (content.startsWith("ERROR") || content.startsWith("UNKNOWN_CMD")) {
            System.out.printf("[GameBoard] ⚠ ignoré: '%s'%n", content);
            return;
        }

        String cmd = content.split("\\s+")[0];

        switch (cmd) {

            case "INIT" -> handleInit(msg, content);
            case "MOVE" -> handleMove(msg, content);

            default -> {
                System.out.printf("[GameBoard] ⚠ commande inconnue: '%s'%n", content);
                silentReply(msg, "UNKNOWN_CMD " + cmd);
            }
        }
    }

    private void handleInit(ACLMessage msg, String content) {
        String[] t = content.split("\\s+");
        String name = t[1];

        int r = Integer.parseInt(t[2]);
        int c = Integer.parseInt(t[3]);

        int gr = Integer.parseInt(t[4]);
        int gc = Integer.parseInt(t[5]);

        positions.put(name, new int[]{r, c});
        goals.put(name, new int[]{gr, gc});

        if (!agentOrder.contains(name)) {
            agentOrder.add(name);
        }

        // register reputation manager
        ACLMessage reg = new ACLMessage(ACLMessage.REQUEST);
        reg.addReceiver(REP_MGR);
        reg.setContent("REGISTER_AGENT name=" + name);
        send(reg);

        silentReply(msg, "INIT_OK");
    }

    private void handleMove(ACLMessage msg, String content) {

        String name = content.split("\\s+")[1];

        String current = agentOrder.get(currentTurn % agentOrder.size());

        if (!name.equals(current)) {
            silentReply(msg, "NOT_YOUR_TURN");
            return;
        }

        currentTurn++;

        // tick rep manager
        ACLMessage tick = new ACLMessage(ACLMessage.REQUEST);
        tick.addReceiver(REP_MGR);
        tick.setContent("TICK");
        send(tick);

        silentReply(msg, "MOVE_OK");
    }

    private void silentReply(ACLMessage msg, String content) {
        ACLMessage r = msg.createReply();
        r.setPerformative(ACLMessage.INFORM);
        r.setContent(content);
        send(r);
    }
}