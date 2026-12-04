package com.example.companionmod.entity.brain;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java situational comment bank, rate limiter, anti-repeat tracker, and LLM subtitle
 * sanitizer for {@link CompanionBrain} and client-side idle commentary.
 */
public final class IdleComments {
    public static final int MIN_COMMENT_INTERVAL_TICKS = 1800;
    public static final int MAX_COMMENT_JITTER_TICKS = 1200;
    public static final int SILENCE_AFTER_SPEECH_TICKS = 1200;
    public static final int WELCOME_MIN_GAP_TICKS = 200;
    public static final long LLM_COMMENT_COOLDOWN_MS = 120_000L;
    public static final long LLM_ERROR_BACKOFF_MS = 300_000L;
    public static final long LLM_SILENCE_AFTER_SPEECH_MS = 60_000L;
    public static final int MAX_SUBTITLE_CHARS = 90;

    private static final int RECENT_MEMORY = 4;

    public enum Situation {
        OWNER_RETURNED,
        OWNER_RETURNED_TIDIED,
        OWNER_AWAY,
        NIGHTFALL,
        STORM,
        SUNRISE,
        SMELTING,
        SORTED_CHEST,
        SORTED_BAG,
        FARMING,
        TORCH_PLACED,
        SLEEPING,
        PEACEFUL_IDLE
    }

    private static final Map<Situation, List<String>> LINES = new EnumMap<>(Situation.class);

    static {
        LINES.put(Situation.OWNER_RETURNED, List.of(
                "Hey, you're back!",
                "Welcome back. Everything's quiet here.",
                "Good to see you back at camp."
        ));
        LINES.put(Situation.OWNER_RETURNED_TIDIED, List.of(
                "Welcome back! I tidied up a bit while you were away.",
                "Hey, you're back! I kept the camp sorted while you were out.",
                "Good to see you! Got a few chores done around here."
        ));
        LINES.put(Situation.OWNER_AWAY, List.of(
                "Quiet around camp today.",
                "Holding down the fort while you're away.",
                "Just keeping an eye on things here."
        ));
        LINES.put(Situation.NIGHTFALL, List.of(
                "Getting dark out. Better keep an eye open.",
                "Sun's going down. Camp should hold fine.",
                "Night's settling in over the camp."
        ));
        LINES.put(Situation.STORM, List.of(
                "Sounds like a rough storm rolling in.",
                "Rain's coming down hard out here.",
                "Thunder already... glad camp's right here."
        ));
        LINES.put(Situation.SUNRISE, List.of(
                "Morning already. Looks clear out there.",
                "Sun's up. Fresh start to the day.",
                "Dawn's breaking nicely."
        ));
        LINES.put(Situation.SMELTING, List.of(
                "Got the furnace working on a few things.",
                "Tending the furnace for a bit.",
                "Finished up at the furnace."
        ));
        LINES.put(Situation.SORTED_CHEST, List.of(
                "Tidied up that chest.",
                "Got this chest sorted out.",
                "Stacked and organized the storage."
        ));
        LINES.put(Situation.SORTED_BAG, List.of(
                "Finally got my bag organized.",
                "Cleared up the clutter in my pack.",
                "That's my pack sorted."
        ));
        LINES.put(Situation.FARMING, List.of(
                "Harvested the ripe crops and replanted.",
                "Tended the garden patch nearby.",
                "Crops are looking neat again."
        ));
        LINES.put(Situation.TORCH_PLACED, List.of(
                "Lit up a dark corner over here.",
                "Dropped a torch so nothing spawns there.",
                "Much brighter around this spot now."
        ));
        LINES.put(Situation.SLEEPING, List.of(
                "Gonna catch some sleep till morning.",
                "Turning in for the night.",
                "Resting up before daybreak."
        ));
        LINES.put(Situation.PEACEFUL_IDLE, List.of(
                "All calm around camp.",
                "Nice and peaceful right here.",
                "Everything looks steady for now.",
                "Just stretching my legs around camp."
        ));
    }

    private IdleComments() {}

    public static List<String> linesFor(Situation situation) {
        return LINES.getOrDefault(situation, List.of());
    }

    public static final class CommentTracker {
        private long nextAllowedTick = 0L;
        private long lastWelcomeTick = -WELCOME_MIN_GAP_TICKS;
        private final ArrayDeque<String> recent = new ArrayDeque<>();

        public boolean canSpeak(long now, int ticksSinceLastAnySpeech, boolean suppressed) {
            return !suppressed
                    && now >= nextAllowedTick
                    && ticksSinceLastAnySpeech >= SILENCE_AFTER_SPEECH_TICKS;
        }

        public String pickLine(Situation sit, long now, int lineRoll, int jitterRoll) {
            List<String> pool = linesFor(sit);
            if (pool.isEmpty()) return "";
            int start = Math.floorMod(lineRoll, pool.size());
            String chosen = null;
            for (int i = 0; i < pool.size(); i++) {
                String candidate = pool.get((start + i) % pool.size());
                if (!recent.contains(candidate)) {
                    chosen = candidate;
                    break;
                }
            }
            if (chosen == null) {
                chosen = pool.get(start);
            }
            recent.addLast(chosen);
            while (recent.size() > RECENT_MEMORY) {
                recent.removeFirst();
            }
            nextAllowedTick = now + MIN_COMMENT_INTERVAL_TICKS + Math.floorMod(jitterRoll, MAX_COMMENT_JITTER_TICKS + 1);
            return chosen;
        }

        public String forceWelcomeBack(boolean didChoresOffline, long now, int lineRoll, int jitterRoll) {
            if (now - lastWelcomeTick < WELCOME_MIN_GAP_TICKS) return "";
            lastWelcomeTick = now;
            return pickLine(
                    didChoresOffline ? Situation.OWNER_RETURNED_TIDIED : Situation.OWNER_RETURNED,
                    now, lineRoll, jitterRoll);
        }

        public void pushBack(long untilTick) {
            nextAllowedTick = Math.max(nextAllowedTick, untilTick);
        }
    }

    public static String sanitizeLlmComment(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String s = raw.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) return "";
        if (s.contains("```")) return "";

        s = stripOuterQuotes(s);
        s = stripSpeakerPrefix(s);
        s = stripOuterQuotes(s);
        if (s.isEmpty()) return "";

        if (s.startsWith("{") || s.startsWith("[")) return "";
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.contains("as an ai")
                || lower.contains("i cannot")
                || lower.contains("i'm sorry, i can")
                || lower.contains("language model")) {
            return "";
        }

        s = takeFirstSentence(s);
        s = s.trim();
        if (s.length() < 3) return "";

        if (s.length() > MAX_SUBTITLE_CHARS) {
            int limit = Math.max(1, MAX_SUBTITLE_CHARS - 3);
            int cut = s.lastIndexOf(' ', limit);
            if (cut >= Math.max(12, limit / 2)) {
                s = s.substring(0, cut).trim() + "...";
            } else {
                s = s.substring(0, limit).trim() + "...";
            }
        }
        return s.length() < 3 ? "" : s;
    }

    private static String stripOuterQuotes(String s) {
        String out = s.trim();
        boolean changed = true;
        while (changed && out.length() >= 2) {
            changed = false;
            char first = out.charAt(0);
            char last = out.charAt(out.length() - 1);
            if ((first == '"' && last == '"')
                    || (first == '\'' && last == '\'')
                    || (first == '`' && last == '`')) {
                out = out.substring(1, out.length() - 1).trim();
                changed = true;
            }
        }
        return out;
    }

    private static String stripSpeakerPrefix(String s) {
        String out = s.trim();
        String lower = out.toLowerCase(Locale.ROOT);
        if (lower.startsWith("[companion]")) {
            out = out.substring("[companion]".length()).trim();
            if (out.startsWith(":") || out.startsWith("-")) {
                out = out.substring(1).trim();
            }
        }
        lower = out.toLowerCase(Locale.ROOT);
        if (lower.startsWith("companion:")) {
            out = out.substring("companion:".length()).trim();
        }
        return out;
    }

    private static String takeFirstSentence(String s) {
        for (int i = 0; i < s.length() - 1; i++) {
            char c = s.charAt(i);
            if ((c == '.' || c == '!' || c == '?') && s.charAt(i + 1) == ' ') {
                return s.substring(0, i + 1);
            }
        }
        return s;
    }

    public static boolean shouldClientRequestLlmComment(
            boolean isIdleLife,
            boolean stayMode,
            boolean autonomyEnabled,
            boolean voiceIdle,
            long nowMs,
            long nextAllowedMs,
            long msSinceLastSpeech) {
        return isIdleLife
                && stayMode
                && autonomyEnabled
                && voiceIdle
                && nowMs >= nextAllowedMs
                && msSinceLastSpeech >= LLM_SILENCE_AFTER_SPEECH_MS;
    }
}
