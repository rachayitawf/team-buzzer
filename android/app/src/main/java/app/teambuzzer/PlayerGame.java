package app.teambuzzer;

import java.util.*;
import org.json.JSONObject;

/** A player's side: follows the host's broadcasts and repeats "pressed N ms ago" until the next round. */
final class PlayerGame {
    static final long LOST_MS = 6000;
    final int game, id;
    final String name, host;
    private int round = -1, total;
    private boolean open;
    private double heard, pressedAt = -1, opensAt = -1;
    private final Map<Integer, String> names = new HashMap<>();
    private final Map<Integer, int[]> pages = new HashMap<>();

    PlayerGame(int game, int id, String name, String host, double now) {
        this.game = game; this.id = id; this.name = name; this.host = host; heard = now;
    }

    void hear(Frame f, double at) {
        if (f.game != game) return;
        if (f.type == Frame.PLAYER) { names.put(f.id, f.name); return; }
        heard = at;
        if (f.round != round) { round = f.round; pressedAt = opensAt = -1; pages.clear(); }
        open = f.open;
        // Delays only make this too late, so keep the earliest.
        if (open && (opensAt < 0 || at + f.opensIn < opensAt)) opensAt = at + f.opensIn;
        total = f.total;
        if (f.settled && f.page != Frame.NAME_PAGE) pages.put(f.page, f.ids);
    }

    boolean press(double at) {
        if (!open || at < opensAt || pressedAt >= 0) return false;
        pressedAt = at;
        return true;
    }

    byte[] next(double now) {
        Frame f = new Frame();
        f.type = Frame.PLAYER; f.game = game; f.id = id; f.name = name; f.round = Math.max(round, 0);
        if (pressedAt >= 0) f.age = (int) Math.min(Frame.MAX_AGE + 1, Math.max(0, Math.round(now - pressedAt)));
        return f.pack();
    }

    JSONObject view(double now) throws Exception {
        int pos = 0;
        for (Map.Entry<Integer, int[]> e : pages.entrySet())
            for (int i = 0; i < e.getValue().length; i++) if (e.getValue()[i] == id) pos = e.getKey() * Frame.IDS + i + 1;
        int[] top = pages.get(0);
        String who = top == null || top.length == 0 ? "" : names.containsKey(top[0]) ? names.get(top[0]) : "Someone else";
        return new JSONObject().put("screen", "play").put("name", name).put("host", host).put("round", round).put("open", open && now >= opensAt).put("opening", open && now < opensAt)
            .put("buzzed", pressedAt >= 0).put("pos", pos).put("total", total).put("first", who)
            .put("waiting", round < 0).put("lost", now - heard > LOST_MS);
    }
}
