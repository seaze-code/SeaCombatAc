package kireiko.dev.anticheat.checks.aim.ml;

import kireiko.dev.millennium.ml.data.module.FlagType;

/** Tracks independent RNN windows within one combat session. */
final class RnnEvidence {
    private long session = Long.MIN_VALUE;
    private long lastCountedSample;
    private int confirmations;

    boolean observe(long session, long lastSample, int windowSize, FlagType verdict, int required) {
        if (this.session != session || verdict == FlagType.NORMAL) {
            this.session = session;
            confirmations = 0;
        }
        if (verdict != FlagType.SUSPECTED) {
            return false;
        }
        if (required == 1) {
            return true;
        }
        long newSamples = lastSample - lastCountedSample;
        if (confirmations != 0 && newSamples > 2L * windowSize) {
            confirmations = 0;
        }
        if (confirmations == 0 || newSamples >= windowSize) {
            lastCountedSample = lastSample;
            confirmations = Math.min(required, confirmations + 1);
            return confirmations >= required;
        }
        return false;
    }
}
