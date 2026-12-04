package com.example.companionmod.entity.skill;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Pure-Java recipe query matching, hand-craft eligibility, fuel priority, inventory sorting,
 * bag deposit keep rules, equipment scoring, sleeping conditions, and generic skill sequencing.
 */
public final class SkillRules {
    private static final Set<String> FAMILY_RESULTS = Set.of(
            "planks", "plank", "boat", "slab", "stairs", "door", "fence", "sign", "bed", "wool", "carpet"
    );

    private SkillRules() {}

    public static boolean canHandCraft(int width, int height, int ingredientCount, boolean shaped) {
        if (shaped) return width >= 0 && height >= 0 && width <= 2 && height <= 2;
        return ingredientCount >= 0 && ingredientCount <= 4;
    }

    public static String normalizeItemQuery(String raw) {
        if (raw == null) return "";
        return raw.trim()
                .toLowerCase(Locale.ROOT)
                .replace("minecraft:", "")
                .replace('-', '_')
                .replace(' ', '_');
    }

    public static String singularize(String path) {
        String p = normalizeItemQuery(path);
        if (p.isEmpty()) return "";
        if (p.equals("torches")) return "torch";
        if (p.equals("potatoes")) return "potato";
        if (p.endsWith("berries")) return p.substring(0, p.length() - 3) + "y";
        if (p.length() > 3 && p.endsWith("s")
                && !p.endsWith("ss")
                && !p.endsWith("us")
                && !p.endsWith("is")
                && !p.endsWith("planks")
                && !p.endsWith("glass")
                && !p.endsWith("bricks")
                && !p.endsWith("stairs")
                && !p.endsWith("bars")
                && !p.endsWith("rails")
                && !p.endsWith("seeds")
                && !p.endsWith("boots")
                && !p.endsWith("leggings")
                && !p.endsWith("shears")) {
            return p.substring(0, p.length() - 1);
        }
        return p;
    }

    public static boolean matchesRecipeResult(String resultPath, String query) {
        if (resultPath == null || query == null) return false;
        String r = normalizeItemQuery(resultPath);
        String q = normalizeItemQuery(query);
        if (r.isEmpty() || q.isEmpty()) return false;
        String qs = singularize(q);
        if (r.equals(q) || r.equals(qs)) return true;
        if (FAMILY_RESULTS.contains(qs)) {
            String suffix = qs.equals("plank") ? "planks" : qs;
            return r.endsWith("_" + suffix);
        }
        return false;
    }

    /**
     * Lower score = preferred fuel; {@code -1} = never burn useful equipment/furniture/wooden goods.
     */
    public static int fuelPriority(String itemPath) {
        String p = normalizeItemQuery(itemPath);
        if (p.isEmpty()) return -1;
        if (p.endsWith("_pickaxe") || p.endsWith("_axe") || p.endsWith("_shovel")
                || p.endsWith("_hoe") || p.endsWith("_sword") || p.endsWith("_spear")
                || p.endsWith("_helmet") || p.endsWith("_chestplate")
                || p.endsWith("_leggings") || p.endsWith("_boots")
                || p.equals("fishing_rod") || p.equals("bow") || p.equals("crossbow")
                || p.equals("chest") || p.equals("trapped_chest") || p.equals("barrel")
                || p.equals("crafting_table") || p.equals("ladder") || p.equals("jukebox")
                || p.equals("note_block") || p.endsWith("_boat") || p.endsWith("_chest_boat")
                || p.endsWith("_raft") || p.endsWith("_bed") || p.endsWith("_door")
                || p.endsWith("_trapdoor") || p.endsWith("_fence_gate")
                || p.endsWith("_sign") || p.endsWith("_hanging_sign")) {
            return -1;
        }
        if (p.equals("coal") || p.equals("charcoal")) return 1;
        if (p.equals("coal_block")) return 2;
        if (p.equals("dried_kelp_block") || p.equals("blaze_rod") || p.equals("lava_bucket")) return 3;
        if (p.equals("stick") || p.equals("bamboo") || p.equals("scaffolding")) return 4;
        if (p.endsWith("_planks") || p.endsWith("_slab")) return 5;
        if (p.endsWith("_log") || p.endsWith("_wood") || p.endsWith("_stem") || p.endsWith("_hyphae")) return 7;
        return 9;
    }

    public static int itemCategoryOrder(String itemPath, boolean isTool, boolean isArmor, boolean isFood) {
        String p = normalizeItemQuery(itemPath);
        if (isTool || p.endsWith("_sword") || p.endsWith("_pickaxe") || p.endsWith("_axe")
                || p.endsWith("_shovel") || p.endsWith("_hoe") || p.equals("bow")
                || p.equals("crossbow") || p.equals("trident") || p.equals("mace")
                || p.equals("shears") || p.equals("flint_and_steel") || p.equals("fishing_rod")) {
            return 0;
        }
        if (isArmor || p.equals("shield") || p.equals("totem_of_undying")
                || p.endsWith("_helmet") || p.endsWith("_chestplate")
                || p.endsWith("_leggings") || p.endsWith("_boots")) {
            return 1;
        }
        if (isFood) return 2;
        if (p.endsWith("_ore") || p.startsWith("raw_") || p.endsWith("_ingot") || p.endsWith("_nugget")
                || p.equals("coal") || p.equals("charcoal") || p.equals("diamond") || p.equals("emerald")
                || p.equals("lapis_lazuli") || p.equals("quartz") || p.equals("amethyst_shard")
                || p.equals("redstone") || p.equals("ancient_debris") || p.equals("netherite_scrap")) {
            return 3;
        }
        if (p.endsWith("_log") || p.endsWith("_wood") || p.endsWith("_planks") || p.equals("stick")
                || p.equals("bamboo") || p.equals("crafting_table") || p.endsWith("_slab")) {
            return 4;
        }
        if (p.contains("stone") || p.contains("deepslate") || p.equals("dirt") || p.equals("grass_block")
                || p.equals("sand") || p.equals("gravel") || p.equals("netherrack") || p.equals("basalt")
                || p.endsWith("_bricks") || p.endsWith("_concrete") || p.endsWith("_terracotta")
                || p.equals("glass") || p.equals("obsidian") || p.endsWith("_stairs")) {
            return 5;
        }
        if (p.contains("torch") || p.contains("lantern") || p.contains("bucket")
                || p.equals("repeater") || p.equals("comparator") || p.contains("piston")
                || p.equals("hopper") || p.contains("furnace") || p.equals("smoker")
                || p.equals("chest") || p.equals("barrel") || p.equals("ender_pearl")
                || p.equals("compass") || p.equals("clock") || p.endsWith("_bed") || p.equals("ladder")) {
            return 6;
        }
        if (p.endsWith("_sapling") || p.equals("mangrove_propagule") || p.endsWith("_seeds")
                || p.equals("wheat") || p.equals("sugar_cane") || p.equals("cactus")
                || p.equals("bone_meal") || p.equals("dandelion") || p.equals("poppy")) {
            return 7;
        }
        return 8;
    }

    public static int compareSortKeys(int catA, String idA, int countA, int catB, String idB, int countB) {
        int c = Integer.compare(catA, catB);
        if (c != 0) return c;
        String a = idA == null ? "" : idA;
        String b = idB == null ? "" : idB;
        c = a.compareTo(b);
        if (c != 0) return c;
        return Integer.compare(countB, countA);
    }

    public static boolean shouldKeepInBag(
            String itemPath,
            boolean isTool,
            boolean isArmor,
            boolean isFood,
            boolean isTorch,
            int keptFoodStacks,
            int keptTorchStacks) {
        if (isTool || isArmor) return true;
        String p = normalizeItemQuery(itemPath);
        if (p.equals("shield") || p.equals("totem_of_undying") || p.equals("clock") || p.equals("compass")) {
            return true;
        }
        if (isTorch) return keptTorchStacks < 1;
        if (isFood) return keptFoodStacks < 1;
        return false;
    }

    public static double armorScore(double armor, double toughness, int totalEnchantLevels) {
        return armor * 4.0 + toughness * 2.5 + totalEnchantLevels * 1.5;
    }

    public static double weaponScore(double attackDamage, double attackSpeed, int totalEnchantLevels) {
        return attackDamage * Math.max(0.5, attackSpeed) + totalEnchantLevels * 2.0;
    }

    /**
     * Idle-life smelt whitelist: only ores/raw metals and raw food are smelted autonomously.
     * Returns {@code 1} for ore-like input (furnace / blast furnace), {@code 2} for raw food
     * (furnace / smoker), {@code 0} for anything else (never auto-smelted: logs, sand, cobble...).
     */
    public static int idleSmeltKind(String itemPath) {
        String p = normalizeItemQuery(itemPath);
        if (p.isEmpty()) return 0;
        if (p.endsWith("_block")) return 0;
        if (p.endsWith("_ore") || p.equals("ancient_debris")
                || p.equals("raw_iron") || p.equals("raw_gold") || p.equals("raw_copper")) {
            return 1;
        }
        return switch (p) {
            case "beef", "porkchop", "chicken", "mutton", "rabbit", "cod", "salmon", "potato", "kelp" -> 2;
            default -> 0;
        };
    }

    public static boolean isIdleSmeltCandidate(String itemPath) {
        return idleSmeltKind(itemPath) != 0;
    }

    /** Whether a furnace of the given kind (0 furnace, 1 blast furnace, 2 smoker) accepts that idle input kind. */
    public static boolean furnaceAcceptsIdleKind(int furnaceKind, int inputKind) {
        if (inputKind == 0) return false;
        if (furnaceKind == 1) return inputKind == 1;
        if (furnaceKind == 2) return inputKind == 2;
        return true;
    }

    /**
     * Merges identical partial stacks and orders the result like a player's "sort" button.
     * Returns a compact list (no empties); index {@code i} is what slot {@code i} should hold.
     */
    public static <T> List<T> mergeAndSort(
            List<T> stacks,
            Predicate<T> isEmpty,
            BiPredicate<T, T> sameKind,
            ToIntFunction<T> count,
            ToIntFunction<T> maxStack,
            BiFunction<T, Integer, T> withCount,
            Comparator<T> order) {
        List<T> merged = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        if (stacks != null) {
            for (T s : stacks) {
                if (s == null || isEmpty.test(s)) continue;
                int remaining = count.applyAsInt(s);
                for (int j = 0; j < merged.size() && remaining > 0; j++) {
                    T existing = merged.get(j);
                    if (!sameKind.test(existing, s)) continue;
                    int space = maxStack.applyAsInt(existing) - counts.get(j);
                    if (space <= 0) continue;
                    int add = Math.min(space, remaining);
                    counts.set(j, counts.get(j) + add);
                    remaining -= add;
                }
                while (remaining > 0) {
                    int put = Math.min(remaining, Math.max(1, maxStack.applyAsInt(s)));
                    merged.add(s);
                    counts.add(put);
                    remaining -= put;
                }
            }
        }
        List<T> out = new ArrayList<>(merged.size());
        for (int j = 0; j < merged.size(); j++) out.add(withCount.apply(merged.get(j), counts.get(j)));
        out.sort(order);
        return out;
    }

    /** True when {@code current} already equals the compact sorted layout (trailing slots empty). */
    public static <T> boolean isLayoutSorted(
            List<T> current, List<T> sorted, Predicate<T> isEmpty, BiPredicate<T, T> sameStackAndCount) {
        if (current == null) return true;
        for (int i = 0; i < current.size(); i++) {
            T cur = current.get(i);
            if (i < sorted.size()) {
                if (cur == null || isEmpty.test(cur) || !sameStackAndCount.test(cur, sorted.get(i))) return false;
            } else if (cur != null && !isEmpty.test(cur)) {
                return false;
            }
        }
        return sorted.size() <= current.size();
    }

    public static boolean canSleepNow(
            boolean isDarkOutside,
            boolean isThundering,
            boolean hostilesNearby,
            boolean bedOccupied) {
        return (isDarkOutside || isThundering) && !hostilesNearby && !bedOccupied;
    }

    /** Composable pure-Java step runner for unit-testing sequential skill pipelines. */
    public static final class StepSequence<C> {
        private final List<Function<C, SkillResult>> steps;
        private int index;

        public StepSequence(List<Function<C, SkillResult>> steps) {
            this.steps = steps == null ? List.of() : new ArrayList<>(steps);
        }

        public int index() {
            return index;
        }

        public SkillResult tick(C context) {
            if (index >= steps.size()) return SkillResult.success();
            SkillResult res = steps.get(index).apply(context);
            if (res == null || res.status() == SkillResult.Status.RUNNING) {
                return SkillResult.running();
            }
            if (res.failed()) {
                return res;
            }
            index++;
            if (index >= steps.size()) {
                return res.reason().isEmpty() ? SkillResult.success() : res;
            }
            return SkillResult.running();
        }
    }
}
