package com.example.companionmod.command;

import java.util.Locale;

/** Everything the player can order the companion to do. Minecraft-free so the voice layer can use it. */
public enum CompanionCommand {
    NONE, FOLLOW, STAY, SIT, STAND, ATTACK, GUARD, DEFENSIVE, PASSIVE, COME, STOP, CONTINUE,
    INVENTORY, BUILD, FARM, PATROL, HEAL, EQUIP, WANDER, RETREAT, SLEEP, WAKE,
    DROP, PICKUP, CRAFT, SMELT, FISH, SEEK_BLOCK, SET_NAME, REVIVE, PLAN,
    REMEMBER, FORGET, SET_SKIN, FEMININE, MASCULINE, PLANT, SURFACE,
    CHUNKS,    // settings toggle: force-load the chunks around the companion (not a gameplay intent)
    AUTONOMY;  // settings toggle: server-side autonomous idle drive

    /** False for appearance/UI/memory/revive/settings packets: they are not a new gameplay intent and must not pause or cancel a plan. */
    public boolean interruptsPlanning() {
        return switch (this) {
            case NONE, PLAN, CONTINUE, INVENTORY, SET_NAME, SET_SKIN, FEMININE, MASCULINE,
                    REMEMBER, FORGET, REVIVE, CHUNKS, AUTONOMY -> false;
            default -> true;
        };
    }

    /** Lenient parser: accepts the canonical verb name plus all synonyms the model or planner may emit. */
    public static CompanionCommand parse(String raw) {
        if (raw == null) return NONE;
        String s = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        switch (s) {
            case "follow": case "follow_me": case "come_along": return FOLLOW;
            case "stay": case "wait": case "hold": case "hold_on": case "pause":
            case "hold_position": case "stand_ground": return STAY;
            case "sit": case "rest": case "sit_down": return SIT;
            case "stand": case "stand_up": case "get_up": return STAND;
            case "attack": case "kill": case "engage":
            case "fight": case "fighting": case "combat":
            case "hunt": case "hunting": case "stalk": return ATTACK;
            case "guard": case "protect": case "aggressive": return GUARD;
            case "defensive": case "defend": case "defense": case "defend_me": case "protect_me": return DEFENSIVE;
            case "passive": case "peaceful": case "dont_fight": case "stand_down": return PASSIVE;
            case "come": case "come_here": case "teleport": case "here": return COME;
            case "stop": case "cancel": case "cease": case "abort": case "halt":
            case "nevermind": case "never_mind": case "stop_everything": case "stop_working":
            case "stop_mining": case "cancel_task": case "cancel_plan": case "stop_attacking": return STOP;
            case "continue": case "resume": case "keep_going": case "carry_on": case "unpause": return CONTINUE;
            case "inventory": case "inv": case "items": case "bag": case "open_inventory": return INVENTORY;
            case "build": case "construct": case "place": case "build_structure": return BUILD;
            case "farm": case "farming": case "harvest_crops": return FARM;
            case "plant": case "replant": case "plant_sapling": case "plant_saplings":
            case "plant_trees": case "reforest": return PLANT;
            case "surface": case "dig_up": case "come_up": case "to_the_surface":
            case "reach_the_surface": case "daylight": return SURFACE;
            case "patrol": case "scout": case "scouting": case "lookout": return PATROL;
            case "heal": case "healing": case "rest_heal": return HEAL;
            case "equip": case "equipment": case "gear": case "armor": return EQUIP;
            case "wander": case "wander_around": case "roam":
            case "explore": case "explore_area": return WANDER;
            case "retreat": case "run_away": case "escape":
            case "flee": case "fleeing": case "run": return RETREAT;
            case "sleep": case "sleeping": case "rest_sleep": return SLEEP;
            case "wake": case "wake_up": case "awake": return WAKE;
            case "drop": case "drop_item": case "throw":
            case "give": case "hand": case "hand_over": return DROP;
            case "pickup": case "pick_up": case "grab_item":
            case "loot": case "collect": case "gather":
            case "take": case "grab": case "hold_item": return PICKUP;
            case "craft": case "crafting": case "make": return CRAFT;
            case "smelt": case "smelting":
            case "cook": case "cooking": case "prepare_food": return SMELT;
            case "fish": case "fishing": case "catch_fish": return FISH;
            case "seek_block": case "find_block": case "look_for_block": case "go_find": case "dig_for":
            case "mine": case "dig": case "break": case "harvest":
            case "seek": case "seeking": case "look_for":
            case "find": case "finding": case "locate":
            case "search": case "searching": case "scan": return SEEK_BLOCK;
            case "remember": case "memorize": case "remember_that": return REMEMBER;
            case "forget": case "forget_that": return FORGET;
            case "set_name": case "rename": case "name": case "call_you": return SET_NAME;
            case "set_skin": case "skin": case "change_skin": case "appearance": return SET_SKIN;
            case "feminine": case "female": case "feminine_model": return FEMININE;
            case "masculine": case "male": case "masculine_model": return MASCULINE;
            case "revive": case "revive_me": case "rescue": case "help_me": return REVIVE;
            case "plan": case "goal": return PLAN;
            case "chunks": case "chunk": case "force_chunks": case "force_load_chunks": case "keep_chunks_loaded": return CHUNKS;
            case "autonomy": case "auto": case "set_autonomy": case "autonomy_mode": return AUTONOMY;
            default: return NONE;
        }
    }
}
