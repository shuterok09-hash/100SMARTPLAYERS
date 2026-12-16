package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

import java.util.Collection;

/**
 * Scores hostile entities as individual combat choices.
 *
 * The score intentionally combines immediate danger, visibility, distance and the
 * opportunity to finish a weakened opponent. Current-target stability prevents
 * target oscillation, while a direct attacker can override that stability bonus.
 */
public final class NpcCombatTargetScorer {
    public enum TargetKind {
        HOSTILE_MOB(0),
        HOSTILE_NPC(8),
        HOSTILE_PLAYER(10);

        private final int priorityBonus;

        TargetKind(int priorityBonus) {
            this.priorityBonus = priorityBonus;
        }
    }

    public record Candidate<T>(
            String id,
            T target,
            TargetKind kind,
            double distanceSquared,
            double healthFraction,
            boolean visible,
            boolean attackingNpc,
            boolean engagedElsewhere,
            boolean currentTarget,
            int threatRating) {
        public Candidate(String id, T target, TargetKind kind, double distanceSquared,
                         double healthFraction, boolean visible, boolean attackingNpc,
                         boolean engagedElsewhere, boolean currentTarget) {
            this(id, target, kind, distanceSquared, healthFraction, visible, attackingNpc,
                    engagedElsewhere, currentTarget, 0);
        }

        public Candidate {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("Target id must not be blank");
            if (target == null) throw new IllegalArgumentException("Target must not be null");
            if (kind == null) throw new IllegalArgumentException("Target kind must not be null");
            if (!Double.isFinite(distanceSquared) || distanceSquared < 0.0D) {
                throw new IllegalArgumentException("Target distance must be finite and non-negative");
            }
            if (!Double.isFinite(healthFraction)) {
                healthFraction = 1.0D;
            }
            healthFraction = Math.max(0.0D, Math.min(1.0D, healthFraction));
            threatRating = Math.max(0, Math.min(60, threatRating));
        }
    }

    private NpcCombatTargetScorer() {
    }

    /** Returns the strongest valid candidate; stable identity order breaks exact ties. */
    public static <T> Candidate<T> selectBest(NpcProfile profile,
                                               Collection<Candidate<T>> candidates) {
        if (profile == null || candidates == null || candidates.isEmpty()) return null;

        Candidate<T> best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Candidate<T> candidate : candidates) {
            if (candidate == null || (candidate.engagedElsewhere() && !candidate.attackingNpc())) continue;
            int candidateScore = score(profile, candidate);
            if (best == null || candidateScore > bestScore
                    || (candidateScore == bestScore && candidate.id().compareTo(best.id()) < 0)) {
                best = candidate;
                bestScore = candidateScore;
            }
        }
        return best;
    }

    /**
     * Initial acquisition is intentionally stricter than mid-fight target review.
     * A distant passive hostile must not steal time from food, item pickup or a committed
     * personal objective; a mob already targeting this NPC remains an immediate threat.
     */
    public static <T> Candidate<T> selectBestImmediateThreat(NpcProfile profile,
                                                              Collection<Candidate<T>> candidates) {
        if (profile == null || candidates == null || candidates.isEmpty()) return null;
        java.util.List<Candidate<T>> immediate = candidates.stream()
                .filter(candidate -> candidate != null && !candidate.engagedElsewhere()
                        && (candidate.attackingNpc()
                            || (candidate.visible() && candidate.distanceSquared() <= 64.0D)))
                .toList();
        return selectBest(profile, immediate);
    }

    /**
     * Intrinsic threat class. Creepers become especially urgent at close range;
     * ranged threats and high-damage Nether enemies remain important even before
     * they land their first hit. The result is deliberately capped.
     */
    public static int threatRating(String entityPath, double distanceSquared, boolean attackingNpc) {
        if (entityPath == null) return attackingNpc ? 8 : 0;
        int rating = switch (entityPath) {
            case "warden" -> 52;
            case "creeper" -> distanceSquared <= 64.0D ? 54 : distanceSquared <= 196.0D ? 42 : 28;
            case "ravager", "evoker" -> 34;
            case "ghast", "witch", "wither_skeleton" -> 30;
            case "hoglin", "vindicator", "vex" -> 26;
            case "blaze", "pillager", "skeleton", "stray" -> 22;
            case "cave_spider", "enderman" -> 19;
            case "drowned", "husk", "spider" -> 14;
            case "zombie", "skeleton_horseman" -> 8;
            default -> 4;
        };
        if (attackingNpc) rating += 8;
        return Math.max(0, Math.min(60, rating));
    }

    /** Explainable score used by both acquisition and target-switch decisions. */
    public static int score(NpcProfile profile, Candidate<?> candidate) {
        if (profile == null || candidate == null) return Integer.MIN_VALUE;

        int score = 100;
        score -= (int)Math.round(Math.min(48.0D, Math.sqrt(candidate.distanceSquared()) * 3.0D));
        score += candidate.kind().priorityBonus;
        score += candidate.threatRating();
        if (candidate.visible()) score += 18;

        // A mob/player already hurting this NPC is an urgent threat, not merely
        // another enemy in the vicinity. Aggressive identities value pressing back.
        if (candidate.attackingNpc()) {
            score += 82;
            score += (NpcIndividualStrategy.traits(profile).riskTolerance() - 50) / 6;
        }

        // Do not constantly change opponents after every small positional fluctuation.
        if (candidate.currentTarget()) score += 24;

        // A weakened opponent is a realistic opportunity to finish the fight.
        score += (int)Math.round((1.0D - candidate.healthFraction()) * 14.0D);

        if (candidate.engagedElsewhere() && !candidate.attackingNpc()) score -= 110;
        return score;
    }

    /**
     * Requires a meaningful advantage before switching targets. Cautious NPCs need a
     * larger improvement; bold NPCs accept a smaller one. Direct attackers can interrupt
     * the incumbent target immediately when it is not also threatening this NPC.
     */
    public static boolean shouldSwitch(NpcProfile profile,
                                       Candidate<?> current,
                                       Candidate<?> challenger) {
        if (challenger == null) return false;
        if (current == null) return true;
        if (current.id().equals(challenger.id())) return false;
        if (challenger.attackingNpc() && !current.attackingNpc()) return true;

        return score(profile, challenger) >= score(profile, current) + switchMargin(profile);
    }

    /** Cautious identities require a larger score advantage before abandoning a target. */
    public static int switchMargin(NpcProfile profile) {
        int risk = NpcIndividualStrategy.traits(profile).riskTolerance();
        return 18 + (100 - risk) / 7;
    }
}
