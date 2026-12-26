package app.teambuzzer;

import java.util.*;
import org.json.JSONArray;

/** 40 phones broadcasting over a crowded, lossy Bluetooth channel, in simulated time. */
public class RadioSim {
    static final int N = 40;
    static final Random r = new Random(7);

    static class Dev {
        byte[] air, pending;
        double pendingAt, nextAd = r.nextDouble() * 100, nextUpdate = r.nextDouble() * 130, lag = 3 + r.nextDouble() * 10;
    }
    static void check(boolean ok, String m) { if (!ok) throw new AssertionError(m); }

    static void run(double loss, double gapMs) throws Exception {
        int wrong = 0, pairs = 0;
        double worst = 0, spread = 0, now = 1000;
        HostGame h = new HostGame(4242, 254, "Priya");
        Dev hd = new Dev();
        PlayerGame[] p = new PlayerGame[N];
        Dev[] d = new Dev[N];
        for (int i = 0; i < N; i++) { p[i] = new PlayerGame(4242, 1000 + i, i < 2 ? "Asha" : "P" + i, "Priya", now); d[i] = new Dev(); }
        for (int round = 0; round < 4; round++) {
            double start = now, allOpen = -1, firstOpen = -1;
            boolean opened = false;
            double[] when = new double[N];
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < N; i++) order.add(i);
            Collections.shuffle(order, r);
            for (; now < start + 30000; now += 1) {
                if (!opened && now > start + 3000) { check(!p[0].press(now), "locked press must not count"); h.open(now); opened = true; }
                if (opened && allOpen < 0) {
                    boolean all = true, any = false;
                    for (PlayerGame q : p) { boolean o = q.view(now).getBoolean("open"); all &= o; any |= o; }
                    if (any && firstOpen < 0) firstOpen = now;
                    if (all) {
                        allOpen = now;
                        spread = Math.max(spread, now - firstOpen);
                        for (int k = 0; k < N; k++) when[order.get(k)] = now + 200 + k * gapMs;
                    }
                }
                for (int i = 0; i < N; i++) if (allOpen > 0 && when[i] <= now && when[i] > now - 1) check(p[i].press(when[i]), "press");
                for (int i = -1; i < N; i++) {
                    Dev x = i < 0 ? hd : d[i];
                    if (now >= x.nextUpdate) {
                        x.pending = i < 0 ? h.next(now) : p[i].next(now);
                        check(x.pending.length <= Frame.MAX, "too long to broadcast");
                        x.pendingAt = now + x.lag + r.nextDouble() * 15;
                        x.nextUpdate += 130 + r.nextDouble() * 5;
                    }
                    if (x.pending != null && now >= x.pendingAt) { x.air = x.pending; x.pending = null; }
                    if (now < x.nextAd) continue;
                    x.nextAd += 100 + r.nextDouble() * 10;
                    if (x.air == null) continue;
                    Frame f = Frame.parse(x.air);
                    if (i >= 0 && r.nextDouble() > loss) h.hear(f, now + r.nextDouble() * 3);
                    for (int k = 0; k < N; k++) if (k != i && r.nextDouble() > loss) p[k].hear(f, now);
                }
            }
            JSONArray l = h.view(now).getJSONArray("list");
            check(l.length() == N, "only " + l.length() + " buzzes recorded");
            int[] pos = new int[N]; // as shown on each player's own phone
            for (int k = 0; k < N; k++) { pos[k] = p[order.get(k)].view(now).getInt("pos"); check(pos[k] > 0, "position never reached a player"); }
            for (int k = 0; k < N; k++) for (int j = k + 1; j < N; j++) {
                pairs++;
                if (pos[k] > pos[j]) { wrong++; worst = Math.max(worst, (j - k) * gapMs); }
            }
            h.lock(now);
        }
        System.out.printf("%2.0f%% of broadcasts lost, presses %3.0f ms apart: %d of %d pairs swapped, largest swapped gap %.0f ms, phones opened within %.0f ms of each other%n",
            loss * 100, gapMs, wrong, pairs, worst, spread);
        if (gapMs >= 100) check(wrong == 0, "wrong order");
        if (loss < .5) check(spread < 150, "opened unevenly");
        check(worst <= 80, "swapped too large a gap");
    }

    public static void main(String[] a) throws Exception {
        run(.3, 100); run(.6, 100); run(.3, 50); run(.3, 20); run(.6, 20);
        Frame f = new Frame();
        f.type = Frame.PLAYER; f.name = "प्रियंका शर्मा";
        String n = Frame.parse(f.pack()).name;
        check(n.length() > 3 && !n.contains("\uFFFD"), "name split badly");
        System.out.println("ok");
    }
}
