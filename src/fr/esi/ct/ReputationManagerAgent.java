package fr.esi.ct;

import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.lang.acl.ACLMessage;

import java.util.*;

public class ReputationManagerAgent extends Agent {

    private final Map<String, Double> reputations = new HashMap<>();
    private final List<String> knownAgents = new ArrayList<>();

    private static final double INITIAL_SCORE = 0.60;
    private static final double TRUST_THRESHOLD = 0.35;

    private int globalTurn = 0;

    @Override
    protected void setup() {

        System.out.println("\n╔════════════════════════════════════╗");
        System.out.println("║   REPUTATION MANAGER DÉMARRÉ       ║");
        System.out.println("╚════════════════════════════════════╝\n");

        addBehaviour(new CyclicBehaviour() {
            @Override
            public void action() {
                ACLMessage msg = receive();
                if (msg == null) { block(); return; }

                handleMessage(msg);
            }
        });
    }

    private void handleMessage(ACLMessage msg) {

        String content = msg.getContent();
        if (content == null) return;

        content = content.trim();

        // ✅ STOP BOUCLES D'ERREUR
        if (content.startsWith("ERROR") || content.startsWith("UNKNOWN_CMD")) {
            System.out.printf("[RepMgr] ⚠ ignoré: '%s'%n", content);
            return;
        }

        if (content.startsWith("GET_REPUTATION")) handleGet(msg, content);
        else if (content.startsWith("REGISTER_AGENT")) handleRegister(msg, content);
        else if (content.startsWith("TICK")) {
            globalTurn++;
            reply(msg, "TICK_OK " + globalTurn);
        }
        else if (content.startsWith("BROADCAST_SCORES")) {
            reply(msg, "SCORES_PRINTED");
        }
        else {
            System.out.printf("[RepMgr] ⚠ commande inconnue: '%s'%n", content);
            reply(msg, "ERROR unknown_command=" + content);
        }
    }

    private void handleRegister(ACLMessage msg, String content) {
        String name = extract(content, "name=");
        if (!name.isEmpty() && !knownAgents.contains(name)) {
            knownAgents.add(name);
        }
        reply(msg, "REGISTERED");
    }

    private void handleGet(ACLMessage msg, String content) {
        String observer = extract(content, "observer=");
        String target = extract(content, "target=");

        double score = reputations.getOrDefault(observer + "::" + target, INITIAL_SCORE);

        reply(msg,
                "REP_RESPONSE score=" + score +
                        " trusted=" + (score >= TRUST_THRESHOLD));
    }

    private void reply(ACLMessage msg, String content) {
        ACLMessage r = msg.createReply();
        r.setPerformative(ACLMessage.INFORM);
        r.setContent(content);
        send(r);
    }

    private String extract(String s, String key) {
        int i = s.indexOf(key);
        if (i < 0) return "";
        return s.substring(i + key.length()).split(" ")[0];
    }
}