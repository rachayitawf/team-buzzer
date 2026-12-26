package app.teambuzzer;

import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The host's side. Each buzz says how long ago the button was pressed, so press time = heard time - age.
 * Delays only ever make that too late, so the earliest estimate from several broadcasts is the most accurate.
 */
final class HostGame {
    static final long LEAD_MS = 1200;    // countdown before opening, so all phones hear it first
    static final long SETTLE_MS = 1200;  // collect broadcasts this long after the first buzz before showing an order
    static final long REFINE_MS = 4000;  // keep improving a player's time for this long
    static final long AWAY_MS = 8000;
    static final long CLOSE_MS = 50;     // gaps below this are within Bluetooth's timing error

    static final class Player { int id; String name; double heard; }
    static final class Buzz { Player who; double at, first; }

    final int game;
    final String name;
    private int round, turn;
    private boolean open;
    private double openedAt, closedAt, firstHeard;
    private final Map<Integer, Player> players = new LinkedHashMap<>();
    private final List<Buzz> buzzes = new ArrayList<>();

    HostGame(int game, int round, String name) { this.game = game; this.round = round & 0xFF; this.name = name; }

    void open(double now) { round = (round + 1) & 0xFF; buzzes.clear(); open = true; openedAt = now + LEAD_MS; closedAt = 0; }
    void lock(double now) { if (open) { open = false; closedAt = now; } }

    void hear(Frame f, double at) {
        if (f.type != Frame.PLAYER || f.game != game) return;
        Player p = players.get(f.id);
        if (p == null) { if (players.size() >= 200) return; p = new Player(); p.id = f.id; players.put(f.id, p); }
        p.heard = at;
        p.name = f.name;
        if (f.age > Frame.MAX_AGE || f.round != round) return;
        double pressed = Math.max(at - f.age, openedAt);
        for (Buzz b : buzzes) if (b.who == p) {
            if (at - b.first < REFINE_MS && pressed < b.at) { b.at = pressed; sort(); }
            return;
        }
        // A press made before the host locked still counts if it was only heard late.
        if (!open && !(closedAt > 0 && pressed <= closedAt)) return;
        Buzz b = new Buzz();
        b.who = p; b.at = pressed; b.first = at;
        if (buzzes.isEmpty()) firstHeard = at;
        buzzes.add(b);
        sort();
    }
    private void sort() { Collections.sort(buzzes, (a, b) -> Double.compare(a.at, b.at)); }
    boolean settled(double now) { return !buzzes.isEmpty() && now - firstHeard >= SETTLE_MS; }

    /** Next broadcast: takes turns between the host's name and pages of the finishing order. */
    byte[] next(double now) {
        Frame f = new Frame();
        f.type = Frame.HOST; f.game = game; f.round = round; f.open = open;
        f.opensIn = open ? (int) Math.max(0, openedAt - now) : 0;
        f.settled = settled(now);
        f.total = f.settled ? buzzes.size() : 0;
        int pages = (f.total + Frame.IDS - 1) / Frame.IDS, k = turn++ % (pages + 1);
        if (k == pages) { f.page = Frame.NAME_PAGE; f.name = name; }
        else {
            f.page = k;
            f.ids = new int[Math.min(Frame.IDS, f.total - k * Frame.IDS)];
            for (int i = 0; i < f.ids.length; i++) f.ids[i] = buzzes.get(k * Frame.IDS + i).who.id;
        }
        return f.pack();
    }

    /** Two people with the same name become "Asha" and "Asha (2)". */
    private Map<Integer, String> labels() {
        Map<Integer, String> out = new HashMap<>();
        Map<String, Integer> seen = new HashMap<>();
        for (Player p : players.values()) {
            String k = p.name.toLowerCase(Locale.ROOT);
            int n = seen.containsKey(k) ? seen.get(k) + 1 : 1;
            seen.put(k, n);
            out.put(p.id, n == 1 ? p.name : p.name + " (" + n + ")");
        }
        return out;
    }

    JSONObject view(double now) throws Exception {
        Map<Integer, String> label = labels();
        boolean settled = settled(now);
        JSONArray list = new JSONArray(), people = new JSONArray();
        if (settled) for (int i = 0; i < buzzes.size(); i++) {
            Buzz b = buzzes.get(i);
            list.put(new JSONObject().put("name", label.get(b.who.id)).put("gap", Math.round(b.at - buzzes.get(0).at))
                .put("close", i > 0 && b.at - buzzes.get(i - 1).at < CLOSE_MS));
        }
        for (Player p : players.values()) people.put(new JSONObject().put("name", label.get(p.id)).put("on", now - p.heard < AWAY_MS));
        return new JSONObject().put("screen", "host").put("round", round).put("open", open).put("opening", open && now < openedAt).put("name", name)
            .put("settling", !buzzes.isEmpty() && !settled).put("list", list).put("players", people);
    }
}
