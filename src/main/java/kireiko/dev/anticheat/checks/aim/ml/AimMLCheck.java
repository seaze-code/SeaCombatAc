package kireiko.dev.anticheat.checks.aim.ml;

import kireiko.dev.anticheat.api.PacketCheckHandler;
import kireiko.dev.anticheat.api.data.ConfigLabel;
import kireiko.dev.anticheat.api.events.RotationEvent;
import kireiko.dev.anticheat.api.events.UseEntityEvent;
import kireiko.dev.anticheat.api.player.PlayerProfile;
import kireiko.dev.anticheat.core.AsyncScheduler;
import kireiko.dev.anticheat.managers.CheckManager;
import kireiko.dev.anticheat.managers.DatasetManager;
import kireiko.dev.anticheat.utils.ConfigCache;
import kireiko.dev.millennium.ml.ClientML;
import kireiko.dev.millennium.ml.FactoryML;
import kireiko.dev.millennium.ml.data.ObjectML;
import kireiko.dev.millennium.ml.data.ResultML;
import kireiko.dev.millennium.ml.data.module.FlagType;
import kireiko.dev.millennium.ml.data.module.ModuleML;
import kireiko.dev.millennium.ml.data.module.ModuleResultML;
import kireiko.dev.millennium.ml.logic.Millennium;
import kireiko.dev.millennium.ml.logic.ModelVer;
import kireiko.dev.millennium.vectors.Vec2f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class AimMLCheck implements PacketCheckHandler {

    private static final long COMBAT_GAP = TimeUnit.SECONDS.toNanos(3);
    private static final long MAX_RESULT_AGE = TimeUnit.SECONDS.toNanos(3);
    private static final int DEFAULT_RNN_WINDOW = 100;
    private static final int DEFAULT_LEGACY_WINDOW = 300;
    private static final int DEFAULT_CONFIRMATIONS = 2;
    public static final Map<UUID, Boolean> RECORDING = new ConcurrentHashMap<>();

    private final PlayerProfile profile;
    private final UUID playerId;
    private final Deque<Vec2f> rawRotations = new ArrayDeque<>();
    private final Deque<Vec2f> rnnRotations = new ArrayDeque<>();
    private final AtomicBoolean legacyPending = new AtomicBoolean();
    private final AtomicBoolean rnnPending = new AtomicBoolean();
    private final Object resultLock = new Object();
    private final RnnEvidence rnnEvidence = new RnnEvidence();
    private volatile long lastAttack;
    private boolean inCombat;
    private long rotationCount;
    private volatile long combatSession;
    private volatile Map<String, Object> localCfg = new TreeMap<>();

    public AimMLCheck(PlayerProfile profile) {
        this.profile = profile;
        this.playerId = profile == null ? null : profile.getPlayer().getUniqueId();
        if (CheckManager.classCheck(this.getClass())) {
            this.localCfg = CheckManager.getConfig(this.getClass());
        }
    }

    @Override
    public ConfigLabel config() {
        localCfg.put("enabled", true);
        localCfg.put("unusual_vl", 10);
        localCfg.put("strange_vl", 20);
        localCfg.put("suspected_vl", 40);
        localCfg.put("rnn_window", DEFAULT_RNN_WINDOW);
        localCfg.put("legacy_window", DEFAULT_LEGACY_WINDOW);
        localCfg.put("rnn_confirm_windows", DEFAULT_CONFIRMATIONS);
        localCfg.put("prevent_on_suspected", true);
        return new ConfigLabel("aim_ml", localCfg);
    }

    @Override
    public void applyConfig(Map<String, Object> params) {
        localCfg = params;
    }

    @Override
    public Map<String, Object> getConfig() {
        return localCfg;
    }

    @Override
    public synchronized void event(Object o) {
        if (o instanceof UseEntityEvent) {
            if (((UseEntityEvent) o).isAttack()) {
                long now = System.nanoTime();
                if (!inCombat || now - lastAttack >= COMBAT_GAP) {
                    if (!RECORDING.containsKey(playerId)) {
                        rawRotations.clear();
                        rnnRotations.clear();
                    }
                    combatSession++;
                }
                lastAttack = now;
                inCombat = true;
            }
            return;
        }

        if (!(o instanceof RotationEvent) || profile.isCinematic()) {
            return;
        }

        Map<String, Object> cfg = localCfg;
        if (!enabled(cfg)) {
            return;
        }

        long now = System.nanoTime();
        Boolean recordType = RECORDING.get(playerId);
        if (!inCombat || now - lastAttack >= COMBAT_GAP) {
            if (inCombat) {
                inCombat = false;
                combatSession++;
            }
            if (recordType == null) {
                rawRotations.clear();
                rnnRotations.clear();
            }
            return;
        }

        Vec2f delta = ((RotationEvent) o).getDelta();
        if (!Float.isFinite(delta.getX()) || !Float.isFinite(delta.getY())) {
            return;
        }

        int legacyWindow = window(cfg, "legacy_window", DEFAULT_LEGACY_WINDOW, 10);
        int rnnWindow = window(cfg, "rnn_window", DEFAULT_RNN_WINDOW, 2);
        rotationCount++;
        append(rawRotations, delta, legacyWindow);

        if (recordType != null) {
            rnnRotations.clear();
            profile.getPlayer().sendActionBar("§cRECORDING: " + rawRotations.size() + "/" + legacyWindow);
            if (rawRotations.size() == legacyWindow) {
                List<Vec2f> snapshot = new ArrayList<>(rawRotations);
                AsyncScheduler.run(() -> {
                    DatasetManager.saveSample(modelInput(snapshot), recordType);
                    profile.getPlayer().sendMessage("§a[ML] Saved sample! Total in dataset: " + DatasetManager.getCount());
                });
                rawRotations.clear();
            }
            return;
        }

        append(rnnRotations, delta, rnnWindow);
        if (rnnRotations.size() == rnnWindow) {
            submit(rnnRotations, rnnPending, true, now);
        }
        if (rawRotations.size() == legacyWindow) {
            submit(rawRotations, legacyPending, false, now);
        }
    }

    private static boolean enabled(Map<String, Object> cfg) {
        return Boolean.TRUE.equals(cfg.getOrDefault("enabled", true));
    }

    private static int window(Map<String, Object> cfg, String key, int fallback, int minimum) {
        Object value = cfg.get(key);
        if (value instanceof Number && ((Number) value).intValue() >= minimum) {
            return ((Number) value).intValue();
        }
        return fallback;
    }

    private static void append(Deque<Vec2f> rotations, Vec2f delta, int window) {
        while (rotations.size() >= window) {
            rotations.removeFirst();
        }
        rotations.addLast(delta);
    }

    private void submit(Deque<Vec2f> rotations, AtomicBoolean pending, boolean rnn, long sampledAt) {
        if (!pending.compareAndSet(false, true)) {
            return;
        }
        List<Vec2f> snapshot = new ArrayList<>(rotations);
        long session = combatSession;
        long lastSample = rotationCount;
        try {
            AsyncScheduler.run(() -> {
                try {
                    if (current(session, sampledAt)) {
                        evaluate(snapshot, rnn, session, lastSample, sampledAt);
                    }
                } finally {
                    pending.set(false);
                }
            });
        } catch (RejectedExecutionException ignored) {
            pending.set(false);
            return;
        }
        while (rotations.size() > snapshot.size() / 2) {
            rotations.removeFirst();
        }
    }

    private boolean current(long session, long sampledAt) {
        long now = System.nanoTime();
        return combatSession == session
                && now - sampledAt < MAX_RESULT_AGE
                && now - lastAttack < COMBAT_GAP
                && enabled(localCfg) && !RECORDING.containsKey(playerId);
    }

    private static List<ObjectML> modelInput(List<Vec2f> rotations) {
        List<Double> yaw = new ArrayList<>(rotations.size());
        List<Double> pitch = new ArrayList<>(rotations.size());
        for (Vec2f rotation : rotations) {
            yaw.add((double) rotation.getX());
            pitch.add((double) rotation.getY());
        }
        List<ObjectML> input = new ArrayList<>(2);
        input.add(new ObjectML(yaw));
        input.add(new ObjectML(pitch));
        return input;
    }

    private void evaluate(List<Vec2f> rotations, boolean rnn, long session, long lastSample, long sampledAt) {
        List<ObjectML> input = modelInput(rotations);
        ModuleResultML strongest = null;
        Set<String> flagged = new LinkedHashSet<>();
        for (int i = 0; i < ClientML.MODEL_LIST.size(); i++) {
            ModuleML module = ClientML.MODEL_LIST.get(i);
            if ((module.getVersion() == ModelVer.VERSION_5) != rnn) {
                continue;
            }
            Millennium model = FactoryML.getModel(i);
            if (model == null) {
                continue;
            }
            ResultML result = model.checkData(input);
            if (rnn && !Double.isFinite(result.statisticsResult.UNUSUAL)) {
                continue;
            }
            ModuleResultML verdict = module.getResult(result);
            if (verdict.getType() != FlagType.NORMAL) {
                flagged.add(module.getName());
            }
            if (strongest == null || verdict.getType().getLevel() > strongest.getType().getLevel()
                    || (verdict.getType() == strongest.getType() && verdict.getPriority() > strongest.getPriority())) {
                strongest = verdict;
            }
        }

        synchronized (resultLock) {
            if (strongest == null || !current(session, sampledAt) || !profile.getPlayer().isOnline()) {
                return;
            }
            Map<String, Object> cfg = localCfg;
            boolean prevent = strongest.getType() == FlagType.SUSPECTED || flagged.size() >= 2;
            if (rnn) {
                if (profile.isDebug()) {
                    profile.debug("&dRNN Prob: " + strongest.getInfo() + " (" + strongest.getType() + ")");
                }
                int confirmations = window(cfg, "rnn_confirm_windows", DEFAULT_CONFIRMATIONS, 1);
                prevent = rnnEvidence.observe(session, lastSample, rotations.size(), strongest.getType(), confirmations);
            }
            if (strongest.getType() != FlagType.NORMAL) {
                handleFlag(strongest.getType(), flagged, prevent, cfg);
            }
        }
    }

    private void handleFlag(FlagType type, Set<String> models, boolean prevent, Map<String, Object> cfg) {
        String color;
        float vl;
        switch (type) {
            case UNUSUAL:
                color = "&e";
                vl = ((Number) cfg.getOrDefault("unusual_vl", 10)).floatValue() / 10f;
                break;
            case STRANGE:
                color = "&6";
                vl = ((Number) cfg.getOrDefault("strange_vl", 20)).floatValue() / 10f;
                break;
            case SUSPECTED:
                color = "&c";
                vl = ((Number) cfg.getOrDefault("suspected_vl", 40)).floatValue() / 10f;
                break;
            default:
                return;
        }
        if (models.size() >= 2) {
            vl *= 1.25f;
        }
        if (prevent && Boolean.TRUE.equals(cfg.getOrDefault("prevent_on_suspected", true))
                && ConfigCache.PREVENTION > 0) {
            profile.setAttackBlockToTime(System.currentTimeMillis() + 1200L);
        }
        profile.punish("Aim", "ML", "&fResult: " + color + type + " &8" + models, vl);
    }
}
