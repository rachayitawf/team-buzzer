package app.teambuzzer;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** The two short messages phones broadcast. A Bluetooth broadcast holds 27 bytes at most. */
final class Frame {
    static final int MAX = 27, IDS = 6, NAME_PAGE = 255, NOT_PRESSED = 0xFFFF, MAX_AGE = 60000;
    static final byte[] MAGIC = { 'T', 'B' };
    static final int HOST = 1, PLAYER = 2;

    int type, game, round;
    // Host
    boolean open, settled;
    int opensIn; // ms until the buzzers open, so every phone opens at the same moment
    int total, page;
    int[] ids = new int[0];
    // Player
    int id, age = NOT_PRESSED;
    // Both
    String name;

    byte[] pack() {
        ByteBuffer b = ByteBuffer.allocate(MAX);
        b.put(MAGIC).put((byte) type).putShort((short) game).put((byte) round);
        if (type == HOST) {
            b.put((byte) ((open ? 1 : 0) | (settled ? 2 : 0) | Math.min(63, opensIn / 25) << 2)).put((byte) total).put((byte) page);
            if (page == NAME_PAGE) b.put(cut(name, b.remaining()));
            else for (int i : ids) put3(b, i);
        } else {
            put3(b, id);
            b.putShort((short) age).put(cut(name, b.remaining()));
        }
        return Arrays.copyOf(b.array(), b.position());
    }

    static Frame parse(byte[] d) {
        try {
            if (d == null || d[0] != MAGIC[0] || d[1] != MAGIC[1]) return null;
            ByteBuffer b = ByteBuffer.wrap(d);
            b.position(2);
            Frame f = new Frame();
            f.type = b.get(); f.game = b.getShort() & 0xFFFF; f.round = b.get() & 0xFF;
            if (f.type == HOST) {
                int flags = b.get();
                f.open = (flags & 1) != 0; f.settled = (flags & 2) != 0; f.opensIn = (flags >> 2 & 63) * 25;
                f.total = b.get() & 0xFF; f.page = b.get() & 0xFF;
                if (f.page == NAME_PAGE) f.name = rest(b);
                else { f.ids = new int[b.remaining() / 3]; for (int i = 0; i < f.ids.length; i++) f.ids[i] = get3(b); }
            } else if (f.type == PLAYER) {
                f.id = get3(b); f.age = b.getShort() & 0xFFFF; f.name = rest(b);
            } else return null;
            return f;
        } catch (RuntimeException e) { return null; }
    }

    private static void put3(ByteBuffer b, int v) { b.put((byte) (v >> 16)).put((byte) (v >> 8)).put((byte) v); }
    private static int get3(ByteBuffer b) { return (b.get() & 0xFF) << 16 | (b.get() & 0xFF) << 8 | (b.get() & 0xFF); }
    private static String rest(ByteBuffer b) { return new String(b.array(), b.position(), b.remaining(), StandardCharsets.UTF_8); }

    /** Shortens a name to fit without splitting a letter. */
    static byte[] cut(String s, int max) {
        while (s.getBytes(StandardCharsets.UTF_8).length > max) s = s.substring(0, s.offsetByCodePoints(s.length(), -1));
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
