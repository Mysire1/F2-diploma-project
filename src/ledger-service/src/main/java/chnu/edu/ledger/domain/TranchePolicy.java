package chnu.edu.ledger.domain;

public final class TranchePolicy {

    private TranchePolicy() {
    }

    public static long amount(long escrowBalance, long alreadyReleased, int cumulativeTrancheBp) {
        if (escrowBalance < 0 || alreadyReleased < 0 || cumulativeTrancheBp <= 0 || cumulativeTrancheBp > 10_000) {
            throw new IllegalArgumentException("Invalid tranche input");
        }
        long raised = Math.addExact(escrowBalance, alreadyReleased);
        long due = Math.multiplyExact(raised, (long) cumulativeTrancheBp) / 10_000;
        return Math.max(0, due - alreadyReleased);
    }
}
