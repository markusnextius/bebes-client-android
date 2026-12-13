package net.bebes.protocol.client;

/** What remains active between two authenticated connections. State is discarded on explicit stop. */
final class RecoveryPolicy {
    enum Action { STOP, HOLD, RETRY, GUARDED_RETRY }
    static Action afterLoss(boolean userWantsVpn, boolean autoReconnect, boolean guard, boolean fatal) {
        if (!userWantsVpn) return Action.STOP;
        if (!autoReconnect || fatal) return guard ? Action.HOLD : Action.STOP;
        return guard ? Action.GUARDED_RETRY : Action.RETRY;
    }
    static long retryDelay(int failures) {
        return Math.min(30000L,1000L << Math.min(5,Math.max(0,failures-1)));
    }
    static long retryDelay(int failures, boolean restoringQuic) {
        // Cover the gateway's ten-second idle timeout before backing off.
        if (restoringQuic && failures <= 7) return Math.min(2000L, retryDelay(failures));
        return retryDelay(failures);
    }
    // A reachable path takes priority over transport preferences (rank ranges from 1 to 13).
    static long networkScore(int rank, int failedConnections) {
        return rank - 100L * failedConnections;
    }
}
