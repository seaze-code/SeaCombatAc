package kireiko.dev.anticheat.api.data;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Bounded combat flag history for the lifetime of a player profile. */
public final class CombatEvidence {
    private static final int MAX_ENTRIES = 32;
    private static final long HISTORY = TimeUnit.MINUTES.toNanos(2);
    private static final long REVIEW_WINDOW = TimeUnit.SECONDS.toNanos(20);
    private static final long REVIEW_COOLDOWN = TimeUnit.SECONDS.toNanos(30);

    private final Deque<Entry> entries = new ArrayDeque<>();
    private final EnumMap<Signal, Long> lastSeen = new EnumMap<>(Signal.class);
    private long lastReview;
    private boolean reviewed;

    public synchronized Set<Signal> record(String check, String component, String detail,
                                           float addedVl, float totalVl, long ping, long now) {
        Signal signal = Signal.from(check, component);
        if (signal == null || !Float.isFinite(addedVl) || addedVl <= 0) {
            return null;
        }

        expire(now);
        if (entries.size() >= MAX_ENTRIES) {
            entries.removeFirst();
        }
        entries.addLast(new Entry(now, signal, check, component, detail, addedVl, totalVl, ping));
        lastSeen.put(signal, now);

        if (lastSeen.size() < 3 || (reviewed && now - lastReview < REVIEW_COOLDOWN)) {
            return null;
        }
        EnumSet<Signal> recent = EnumSet.noneOf(Signal.class);
        lastSeen.forEach((family, seenAt) -> {
            if (now - seenAt <= REVIEW_WINDOW) {
                recent.add(family);
            }
        });
        if (recent.size() < 3) {
            return null;
        }
        lastReview = now;
        reviewed = true;
        return recent;
    }

    public synchronized List<Entry> recent(long now, int limit) {
        expire(now);
        int count = Math.max(0, Math.min(limit, entries.size()));
        List<Entry> result = new ArrayList<>(count);
        Iterator<Entry> cursor = entries.descendingIterator();
        while (result.size() < count) {
            result.add(cursor.next());
        }
        return result;
    }

    private void expire(long now) {
        while (!entries.isEmpty() && now - entries.getFirst().time > HISTORY) {
            entries.removeFirst();
        }
    }

    public enum Signal {
        AIM, REACH, INPUT_TIMING, TARGET_SWITCH, CRITICALS, LATENCY;

        static Signal from(String check, String component) {
            switch (check) {
                case "Aim": return AIM;
                case "Reach": return REACH;
                case "AutoClicker": return INPUT_TIMING;
                case "Criticals": return CRITICALS;
                case "KillAura":
                    if ("Angle".equals(component)) return AIM;
                    if ("NoSwing".equals(component)) return INPUT_TIMING;
                    if ("MultiAura".equals(component)) return TARGET_SWITCH;
                    return null;
                case "CombatAI":
                    if ("SnapLock".equals(component) || "TriggerBot".equals(component)) return AIM;
                    if ("AutoBlock".equals(component)) return INPUT_TIMING;
                    if ("Backtrack".equals(component)) return LATENCY;
                    return null;
                default: return null;
            }
        }
    }

    public static final class Entry {
        private final long time;
        public final Signal signal;
        public final String check;
        public final String component;
        public final String detail;
        public final float addedVl;
        public final float totalVl;
        public final long ping;

        Entry(long time, Signal signal, String check, String component, String detail,
              float addedVl, float totalVl, long ping) {
            this.time = time;
            this.signal = signal;
            this.check = check;
            this.component = component;
            this.detail = detail;
            this.addedVl = addedVl;
            this.totalVl = totalVl;
            this.ping = ping;
        }

        public long ageSeconds(long now) {
            return TimeUnit.NANOSECONDS.toSeconds(now - time);
        }
    }
}
