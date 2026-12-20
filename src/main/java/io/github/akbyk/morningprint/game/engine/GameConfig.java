package io.github.akbyk.morningprint.game.engine;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every tunable number of the game. Defaults follow the spec; the Spring layer binds
 * {@code game.*} in application.yml onto this, so balance changes need no code.
 */
public class GameConfig {

    public String zone = "Europe/Istanbul";

    // --- XP and gold per completion
    public int dailyXp = 5;
    public int dailyGold = 1;
    /** Quest XP by app priority P4, P3, P2, P1. */
    public List<Integer> questXp = new ArrayList<>(List.of(15, 19, 23, 30));
    public List<Integer> questGold = new ArrayList<>(List.of(3, 3, 4, 6));
    public int chainBonusXp = 15;
    public int chainBonusGold = 3;
    public double critXpMultiplier = 1.5;
    public double strengthGoldPerPoint = 0.05;

    // --- Leveling and HP
    public int level2Xp = 500;
    public double levelGrowth = 1.4;
    public int baseHp = 10;
    public int hpPerLevel = 4;
    public int hpPerVitality = 2;

    // --- Stat growth at the Inn
    public int statGrowthFactor = 15;
    public double neglectDecayChance = 0.20;
    public double agilityOnTimeShare = 0.60;
    public int agilityMurphyDays = 5;
    public int luckStreakDays = 7;

    // --- Character creation
    public int startStat = 8;
    public int startGold = 100;
    public int mageMinIq = 11;
    public int graceDays = 3;

    // --- Inn
    public String innTaskTitle = "rest at the inn";
    public int innMinDaysBetweenRests = 5;
    /** Room name -> {cost, heal percent}, cheapest first. */
    public Map<String, List<Integer>> rooms = new LinkedHashMap<>(Map.of());

    // --- Murphy's Ghost
    public int murphyDailyGoalFallback = 5;
    public int murphyXp = 20;
    public int murphyGold = 5;

    // --- Monsters
    public Map<String, Integer> sizeHp = new LinkedHashMap<>(Map.of("OGRE", 30, "DRAGON", 80, "WERDNA", 300));
    public Map<String, Integer> sizeSpawnDays = new LinkedHashMap<>(Map.of("OGRE", 10, "DRAGON", 21, "WERDNA", -1));
    public Map<String, Integer> sizeGold = new LinkedHashMap<>(Map.of("OGRE", 60, "DRAGON", 200, "WERDNA", 1000));
    public int killXpPerHp = 5;
    /** Damage base for a daily, then P4, P3, P2, P1. */
    public List<Integer> damageBase = new ArrayList<>(List.of(1, 1, 2, 3, 4));
    public int chainBonusDamage = 2;
    public double weaknessMultiplier = 2.0;
    public double resistMultiplier = 0.5;
    public double critDamageMultiplier = 1.5;
    /** Werdna takes this much extra damage from every I.Q. completion. */
    public int werdnaSplash = 1;

    // --- Fleeing (a Dungeon event deleted, or moved later a third time)
    public double fleeBase = 0.30;
    public double fleePerAgility = 0.04;
    public double fleeMin = 0.10;
    public double fleeMax = 0.80;
    public int laterMovesBeforeFlee = 3;

    // --- Anti-cheat
    /** After this many completions in one day, further ones that day pay softCapFactor of XP and gold. */
    public int softCapPerDay = 40;
    public double softCapFactor = 0.5;

    // --- Printing
    public int murphyCardEvery = 25;

    // --- The backlog (daily tick)
    /** Damage per overdue quest each day, by app priority P4, P3, P2, P1. */
    public List<Integer> overdueDamage = new ArrayList<>(List.of(1, 1, 2, 3));
    public int missedDailyDamage = 2;
    /** Overdue and missed-daily damage in one tick is capped at this share of max HP. */
    public double tickCapShare = 0.40;

    // --- Death, the Temple of Cant, decay
    public int decayDays = 14;
    public int titheDead = 100;
    public int titheAshes = 250;
    public double resurrectBase = 0.55;
    public double resurrectPerVitality = 0.03;
    public double resurrectPerPiety = 0.01;
    public double resurrectPerLuck = 0.01;
    public double resurrectGood = 0.10;
    public double resurrectEvil = -0.15;
    public double resurrectMin = 0.30;
    public double resurrectMax = 0.95;
    public double softcoreInheritShare = 0.10;

    // --- Loot (lists go common, uncommon, rare, legendary)
    public double questDropChance = 0.03;
    public double questDropPerLuck = 0.005;
    public List<Integer> rarityQuestOgre = new ArrayList<>(List.of(60, 25, 12, 3));
    public List<Integer> rarityDragon = new ArrayList<>(List.of(30, 35, 25, 10));
    public List<Integer> rarityWerdna = new ArrayList<>(List.of(0, 0, 0, 100));
    public List<String> itemClasses = new ArrayList<>(List.of("?POTION", "?SCROLL", "?RING", "?STAFF"));
    public List<Integer> identifyPrice = new ArrayList<>(List.of(20, 50, 150, 400));
    public List<Integer> buyPrice = new ArrayList<>(List.of(100, 300, 900, 2500));
    /** A drop whose rarity has no wishlist items becomes this much gold. */
    public List<Integer> goldInstead = new ArrayList<>(List.of(25, 75, 200, 500));
    public double curseChance = 0.10;
    public double curseLessPerLuck = 0.01;
    public int curseLuckPenalty = 2;
    public int uncursePrice = 100;
    public double chaDiscountPerPoint = 0.02;

    // --- Traps (monster chests only)
    public double trapChance = 0.30;
    public double trapAvoidPerAgility = 0.05;
    public double trapAvoidPerLuck = 0.01;
    public double poisonNeedleShare = 0.15;
    public double gasBombShare = 0.10;
    public int alarmHours = 48;

    // --- Alignment (sum of the last 30 days)
    public int alignmentWindowDays = 30;
    public int goodAt = 10;
    public int evilAt = -10;
    public int onTimePoints = 1;
    public int latePoints = -2;
    public int lateAfterDays = 2;
    public int reschedulePoints = -1;
    public int dateRemovedPoints = -1;
    public int abandonedPoints = -1;
    public double evilKillGoldBonus = 0.25;
    /** An overdue or undated quest untouched this long is a zombie; deleting one is free. */
    public int zombieDays = 14;

    // --- Zombies (the backlog that rose)
    public int zombieExtraDamage = 1;
    public int zombieBonusXp = 10;
    /** Tasks in these Todoist projects never hurt or become zombies (e.g. a "Someday" list). */
    public List<String> ignoredProjects = new ArrayList<>();

    // --- CAMP
    public int campCostPerLevel = 10;
    public int campMaxDaysPerMonth = 5;

    // --- Blessings from friends
    public int blessingLuck = 2;
    public int blessingHours = 24;
    public int maxBlessings = 3;

    // --- Spells
    public int spellBasePoints = 2;
    public int spellMaxPoints = 9;
    public int mahalitoDamage = 8;
    public int molitoDamage = 4;
    public int lahalitoDamage = 15;
    public int madaltoDamage = 25;
    public int tiltowaitDamage = 50;
    public int makanitoMaxHp = 10;
    public int mamorlisDays = 7;
    public double mamorlisReduction = 0.25;
    public int malorHours = 24;
    public int diltoTicks = 2;

    public GameConfig() {
        rooms.put("Stables", List.of(0, 0));
        rooms.put("Cots", List.of(10, 25));
        rooms.put("Economy", List.of(50, 50));
        rooms.put("Merchant", List.of(150, 75));
        rooms.put("Royal Suite", List.of(400, 100));
    }

    /** A per-size number; tolerant of how the map keys were written in application.yml. */
    public int bySize(Map<String, Integer> map, Model.Size size) {
        for (Map.Entry<String, Integer> e : map.entrySet()) {
            if (e.getKey().equalsIgnoreCase(size.name())) return e.getValue();
        }
        throw new IllegalStateException("game.rules has no value for size " + size);
    }

    public Model.Alignment alignmentOf(int score) {
        if (score >= goodAt) return Model.Alignment.GOOD;
        if (score <= evilAt) return Model.Alignment.EVIL;
        return Model.Alignment.NEUTRAL;
    }

    public ZoneId zoneId() {
        return ZoneId.of(zone);
    }

    /** XP needed to go from level-1 to level (level 2 costs level2Xp, each next ×levelGrowth). */
    public int xpToReach(int level) {
        if (level <= 1) return 0;
        return (int) Math.round(level2Xp * Math.pow(levelGrowth, level - 2));
    }

    /** Total XP at which a level is reached. */
    public int totalXpFor(int level) {
        int total = 0;
        for (int l = 2; l <= level; l++) total += xpToReach(l);
        return total;
    }

    public int maxHp(int level, int vitality) {
        return Math.max(10, baseHp + hpPerLevel * level + hpPerVitality * (vitality - 10));
    }

    /** Index into questXp/questGold (P4 first). */
    static int priorityIndex(Priority p) {
        return switch (p) {
            case P4 -> 0;
            case P3 -> 1;
            case P2 -> 2;
            case P1 -> 3;
        };
    }

    // ------------------------------------------------------------------ getters and setters (for binding game.rules.* in application.yml)
    public String getZone() { return zone; }
    public void setZone(String v) { this.zone = v; }
    public int getDailyXp() { return dailyXp; }
    public void setDailyXp(int v) { this.dailyXp = v; }
    public int getDailyGold() { return dailyGold; }
    public void setDailyGold(int v) { this.dailyGold = v; }
    public List<Integer> getQuestXp() { return questXp; }
    public void setQuestXp(List<Integer> v) { this.questXp = v; }
    public List<Integer> getQuestGold() { return questGold; }
    public void setQuestGold(List<Integer> v) { this.questGold = v; }
    public int getChainBonusXp() { return chainBonusXp; }
    public void setChainBonusXp(int v) { this.chainBonusXp = v; }
    public int getChainBonusGold() { return chainBonusGold; }
    public void setChainBonusGold(int v) { this.chainBonusGold = v; }
    public double getCritXpMultiplier() { return critXpMultiplier; }
    public void setCritXpMultiplier(double v) { this.critXpMultiplier = v; }
    public double getStrengthGoldPerPoint() { return strengthGoldPerPoint; }
    public void setStrengthGoldPerPoint(double v) { this.strengthGoldPerPoint = v; }
    public int getLevel2Xp() { return level2Xp; }
    public void setLevel2Xp(int v) { this.level2Xp = v; }
    public double getLevelGrowth() { return levelGrowth; }
    public void setLevelGrowth(double v) { this.levelGrowth = v; }
    public int getBaseHp() { return baseHp; }
    public void setBaseHp(int v) { this.baseHp = v; }
    public int getHpPerLevel() { return hpPerLevel; }
    public void setHpPerLevel(int v) { this.hpPerLevel = v; }
    public int getHpPerVitality() { return hpPerVitality; }
    public void setHpPerVitality(int v) { this.hpPerVitality = v; }
    public int getStatGrowthFactor() { return statGrowthFactor; }
    public void setStatGrowthFactor(int v) { this.statGrowthFactor = v; }
    public double getNeglectDecayChance() { return neglectDecayChance; }
    public void setNeglectDecayChance(double v) { this.neglectDecayChance = v; }
    public double getAgilityOnTimeShare() { return agilityOnTimeShare; }
    public void setAgilityOnTimeShare(double v) { this.agilityOnTimeShare = v; }
    public int getAgilityMurphyDays() { return agilityMurphyDays; }
    public void setAgilityMurphyDays(int v) { this.agilityMurphyDays = v; }
    public int getLuckStreakDays() { return luckStreakDays; }
    public void setLuckStreakDays(int v) { this.luckStreakDays = v; }
    public int getStartStat() { return startStat; }
    public void setStartStat(int v) { this.startStat = v; }
    public int getStartGold() { return startGold; }
    public void setStartGold(int v) { this.startGold = v; }
    public int getMageMinIq() { return mageMinIq; }
    public void setMageMinIq(int v) { this.mageMinIq = v; }
    public int getGraceDays() { return graceDays; }
    public void setGraceDays(int v) { this.graceDays = v; }
    public String getInnTaskTitle() { return innTaskTitle; }
    public void setInnTaskTitle(String v) { this.innTaskTitle = v; }
    public int getInnMinDaysBetweenRests() { return innMinDaysBetweenRests; }
    public void setInnMinDaysBetweenRests(int v) { this.innMinDaysBetweenRests = v; }
    public Map<String, List<Integer>> getRooms() { return rooms; }
    public void setRooms(Map<String, List<Integer>> v) { this.rooms = v; }
    public int getMurphyDailyGoalFallback() { return murphyDailyGoalFallback; }
    public void setMurphyDailyGoalFallback(int v) { this.murphyDailyGoalFallback = v; }
    public int getMurphyXp() { return murphyXp; }
    public void setMurphyXp(int v) { this.murphyXp = v; }
    public int getMurphyGold() { return murphyGold; }
    public void setMurphyGold(int v) { this.murphyGold = v; }
    public Map<String, Integer> getSizeHp() { return sizeHp; }
    public void setSizeHp(Map<String, Integer> v) { this.sizeHp = v; }
    public Map<String, Integer> getSizeSpawnDays() { return sizeSpawnDays; }
    public void setSizeSpawnDays(Map<String, Integer> v) { this.sizeSpawnDays = v; }
    public Map<String, Integer> getSizeGold() { return sizeGold; }
    public void setSizeGold(Map<String, Integer> v) { this.sizeGold = v; }
    public int getKillXpPerHp() { return killXpPerHp; }
    public void setKillXpPerHp(int v) { this.killXpPerHp = v; }
    public List<Integer> getDamageBase() { return damageBase; }
    public void setDamageBase(List<Integer> v) { this.damageBase = v; }
    public int getChainBonusDamage() { return chainBonusDamage; }
    public void setChainBonusDamage(int v) { this.chainBonusDamage = v; }
    public double getWeaknessMultiplier() { return weaknessMultiplier; }
    public void setWeaknessMultiplier(double v) { this.weaknessMultiplier = v; }
    public double getResistMultiplier() { return resistMultiplier; }
    public void setResistMultiplier(double v) { this.resistMultiplier = v; }
    public double getCritDamageMultiplier() { return critDamageMultiplier; }
    public void setCritDamageMultiplier(double v) { this.critDamageMultiplier = v; }
    public int getWerdnaSplash() { return werdnaSplash; }
    public void setWerdnaSplash(int v) { this.werdnaSplash = v; }
    public double getFleeBase() { return fleeBase; }
    public void setFleeBase(double v) { this.fleeBase = v; }
    public double getFleePerAgility() { return fleePerAgility; }
    public void setFleePerAgility(double v) { this.fleePerAgility = v; }
    public double getFleeMin() { return fleeMin; }
    public void setFleeMin(double v) { this.fleeMin = v; }
    public double getFleeMax() { return fleeMax; }
    public void setFleeMax(double v) { this.fleeMax = v; }
    public int getLaterMovesBeforeFlee() { return laterMovesBeforeFlee; }
    public void setLaterMovesBeforeFlee(int v) { this.laterMovesBeforeFlee = v; }
    public int getSoftCapPerDay() { return softCapPerDay; }
    public void setSoftCapPerDay(int v) { this.softCapPerDay = v; }
    public double getSoftCapFactor() { return softCapFactor; }
    public void setSoftCapFactor(double v) { this.softCapFactor = v; }
    public int getMurphyCardEvery() { return murphyCardEvery; }
    public void setMurphyCardEvery(int v) { this.murphyCardEvery = v; }
    public List<Integer> getOverdueDamage() { return overdueDamage; }
    public void setOverdueDamage(List<Integer> v) { this.overdueDamage = v; }
    public int getMissedDailyDamage() { return missedDailyDamage; }
    public void setMissedDailyDamage(int v) { this.missedDailyDamage = v; }
    public double getTickCapShare() { return tickCapShare; }
    public void setTickCapShare(double v) { this.tickCapShare = v; }
    public int getDecayDays() { return decayDays; }
    public void setDecayDays(int v) { this.decayDays = v; }
    public int getTitheDead() { return titheDead; }
    public void setTitheDead(int v) { this.titheDead = v; }
    public int getTitheAshes() { return titheAshes; }
    public void setTitheAshes(int v) { this.titheAshes = v; }
    public double getResurrectBase() { return resurrectBase; }
    public void setResurrectBase(double v) { this.resurrectBase = v; }
    public double getResurrectPerVitality() { return resurrectPerVitality; }
    public void setResurrectPerVitality(double v) { this.resurrectPerVitality = v; }
    public double getResurrectPerPiety() { return resurrectPerPiety; }
    public void setResurrectPerPiety(double v) { this.resurrectPerPiety = v; }
    public double getResurrectPerLuck() { return resurrectPerLuck; }
    public void setResurrectPerLuck(double v) { this.resurrectPerLuck = v; }
    public double getResurrectGood() { return resurrectGood; }
    public void setResurrectGood(double v) { this.resurrectGood = v; }
    public double getResurrectEvil() { return resurrectEvil; }
    public void setResurrectEvil(double v) { this.resurrectEvil = v; }
    public double getResurrectMin() { return resurrectMin; }
    public void setResurrectMin(double v) { this.resurrectMin = v; }
    public double getResurrectMax() { return resurrectMax; }
    public void setResurrectMax(double v) { this.resurrectMax = v; }
    public double getSoftcoreInheritShare() { return softcoreInheritShare; }
    public void setSoftcoreInheritShare(double v) { this.softcoreInheritShare = v; }
    public double getQuestDropChance() { return questDropChance; }
    public void setQuestDropChance(double v) { this.questDropChance = v; }
    public double getQuestDropPerLuck() { return questDropPerLuck; }
    public void setQuestDropPerLuck(double v) { this.questDropPerLuck = v; }
    public List<Integer> getRarityQuestOgre() { return rarityQuestOgre; }
    public void setRarityQuestOgre(List<Integer> v) { this.rarityQuestOgre = v; }
    public List<Integer> getRarityDragon() { return rarityDragon; }
    public void setRarityDragon(List<Integer> v) { this.rarityDragon = v; }
    public List<Integer> getRarityWerdna() { return rarityWerdna; }
    public void setRarityWerdna(List<Integer> v) { this.rarityWerdna = v; }
    public List<String> getItemClasses() { return itemClasses; }
    public void setItemClasses(List<String> v) { this.itemClasses = v; }
    public List<Integer> getIdentifyPrice() { return identifyPrice; }
    public void setIdentifyPrice(List<Integer> v) { this.identifyPrice = v; }
    public List<Integer> getBuyPrice() { return buyPrice; }
    public void setBuyPrice(List<Integer> v) { this.buyPrice = v; }
    public List<Integer> getGoldInstead() { return goldInstead; }
    public void setGoldInstead(List<Integer> v) { this.goldInstead = v; }
    public double getCurseChance() { return curseChance; }
    public void setCurseChance(double v) { this.curseChance = v; }
    public double getCurseLessPerLuck() { return curseLessPerLuck; }
    public void setCurseLessPerLuck(double v) { this.curseLessPerLuck = v; }
    public int getCurseLuckPenalty() { return curseLuckPenalty; }
    public void setCurseLuckPenalty(int v) { this.curseLuckPenalty = v; }
    public int getUncursePrice() { return uncursePrice; }
    public void setUncursePrice(int v) { this.uncursePrice = v; }
    public double getChaDiscountPerPoint() { return chaDiscountPerPoint; }
    public void setChaDiscountPerPoint(double v) { this.chaDiscountPerPoint = v; }
    public double getTrapChance() { return trapChance; }
    public void setTrapChance(double v) { this.trapChance = v; }
    public double getTrapAvoidPerAgility() { return trapAvoidPerAgility; }
    public void setTrapAvoidPerAgility(double v) { this.trapAvoidPerAgility = v; }
    public double getTrapAvoidPerLuck() { return trapAvoidPerLuck; }
    public void setTrapAvoidPerLuck(double v) { this.trapAvoidPerLuck = v; }
    public double getPoisonNeedleShare() { return poisonNeedleShare; }
    public void setPoisonNeedleShare(double v) { this.poisonNeedleShare = v; }
    public double getGasBombShare() { return gasBombShare; }
    public void setGasBombShare(double v) { this.gasBombShare = v; }
    public int getAlarmHours() { return alarmHours; }
    public void setAlarmHours(int v) { this.alarmHours = v; }
    public int getAlignmentWindowDays() { return alignmentWindowDays; }
    public void setAlignmentWindowDays(int v) { this.alignmentWindowDays = v; }
    public int getGoodAt() { return goodAt; }
    public void setGoodAt(int v) { this.goodAt = v; }
    public int getEvilAt() { return evilAt; }
    public void setEvilAt(int v) { this.evilAt = v; }
    public int getOnTimePoints() { return onTimePoints; }
    public void setOnTimePoints(int v) { this.onTimePoints = v; }
    public int getLatePoints() { return latePoints; }
    public void setLatePoints(int v) { this.latePoints = v; }
    public int getLateAfterDays() { return lateAfterDays; }
    public void setLateAfterDays(int v) { this.lateAfterDays = v; }
    public int getReschedulePoints() { return reschedulePoints; }
    public void setReschedulePoints(int v) { this.reschedulePoints = v; }
    public int getDateRemovedPoints() { return dateRemovedPoints; }
    public void setDateRemovedPoints(int v) { this.dateRemovedPoints = v; }
    public int getAbandonedPoints() { return abandonedPoints; }
    public void setAbandonedPoints(int v) { this.abandonedPoints = v; }
    public double getEvilKillGoldBonus() { return evilKillGoldBonus; }
    public void setEvilKillGoldBonus(double v) { this.evilKillGoldBonus = v; }
    public int getZombieDays() { return zombieDays; }
    public void setZombieDays(int v) { this.zombieDays = v; }
    public int getZombieExtraDamage() { return zombieExtraDamage; }
    public void setZombieExtraDamage(int v) { this.zombieExtraDamage = v; }
    public int getZombieBonusXp() { return zombieBonusXp; }
    public void setZombieBonusXp(int v) { this.zombieBonusXp = v; }
    public List<String> getIgnoredProjects() { return ignoredProjects; }
    public void setIgnoredProjects(List<String> v) { this.ignoredProjects = v; }
    public int getCampCostPerLevel() { return campCostPerLevel; }
    public void setCampCostPerLevel(int v) { this.campCostPerLevel = v; }
    public int getCampMaxDaysPerMonth() { return campMaxDaysPerMonth; }
    public void setCampMaxDaysPerMonth(int v) { this.campMaxDaysPerMonth = v; }
    public int getBlessingLuck() { return blessingLuck; }
    public void setBlessingLuck(int v) { this.blessingLuck = v; }
    public int getBlessingHours() { return blessingHours; }
    public void setBlessingHours(int v) { this.blessingHours = v; }
    public int getMaxBlessings() { return maxBlessings; }
    public void setMaxBlessings(int v) { this.maxBlessings = v; }
    public int getSpellBasePoints() { return spellBasePoints; }
    public void setSpellBasePoints(int v) { this.spellBasePoints = v; }
    public int getSpellMaxPoints() { return spellMaxPoints; }
    public void setSpellMaxPoints(int v) { this.spellMaxPoints = v; }
    public int getMahalitoDamage() { return mahalitoDamage; }
    public void setMahalitoDamage(int v) { this.mahalitoDamage = v; }
    public int getMolitoDamage() { return molitoDamage; }
    public void setMolitoDamage(int v) { this.molitoDamage = v; }
    public int getLahalitoDamage() { return lahalitoDamage; }
    public void setLahalitoDamage(int v) { this.lahalitoDamage = v; }
    public int getMadaltoDamage() { return madaltoDamage; }
    public void setMadaltoDamage(int v) { this.madaltoDamage = v; }
    public int getTiltowaitDamage() { return tiltowaitDamage; }
    public void setTiltowaitDamage(int v) { this.tiltowaitDamage = v; }
    public int getMakanitoMaxHp() { return makanitoMaxHp; }
    public void setMakanitoMaxHp(int v) { this.makanitoMaxHp = v; }
    public int getMamorlisDays() { return mamorlisDays; }
    public void setMamorlisDays(int v) { this.mamorlisDays = v; }
    public double getMamorlisReduction() { return mamorlisReduction; }
    public void setMamorlisReduction(double v) { this.mamorlisReduction = v; }
    public int getMalorHours() { return malorHours; }
    public void setMalorHours(int v) { this.malorHours = v; }
    public int getDiltoTicks() { return diltoTicks; }
    public void setDiltoTicks(int v) { this.diltoTicks = v; }
}
