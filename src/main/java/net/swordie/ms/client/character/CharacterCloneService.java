package net.swordie.ms.client.character;

import net.swordie.ms.client.Account;
import net.swordie.ms.client.character.avatar.AvatarLook;
import net.swordie.ms.client.character.hyperstats.HyperStatsManager;
import net.swordie.ms.client.character.items.Equip;
import net.swordie.ms.client.character.items.BodyPart;
import net.swordie.ms.client.character.items.Inventory;
import net.swordie.ms.client.character.items.Item;
import net.swordie.ms.client.character.items.ItemOption;
import net.swordie.ms.client.character.keys.FuncKeyMap;
import net.swordie.ms.client.character.skills.CoreAura;
import net.swordie.ms.client.jobs.Job;
import net.swordie.ms.client.jobs.JobManager;
import net.swordie.ms.ServerConstants;
import net.swordie.ms.constants.GameConstants;
import net.swordie.ms.constants.ItemConstants;
import net.swordie.ms.loaders.ForbiddenWordsData;
import net.swordie.ms.enums.InvType;
import net.swordie.ms.enums.BaseStat;
import net.swordie.ms.enums.ItemGrade;
import net.swordie.ms.loaders.ItemData;
import net.swordie.ms.loaders.containerclasses.EquipItemInfo;
import net.swordie.ms.util.FileTime;
import net.swordie.orm.dao.CharDao;
import net.swordie.orm.dao.SworDaoFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

/**
 * Creates an independent Shade character using another character's level,
 * appearance, traits, equipment and ordinary inventory contents.
 *
 * This intentionally does not copy quests, AP/SP, cash inventory, skills,
 * hyper-stat allocations, V Matrix nodes, or custom milestone progress.
 */
public final class CharacterCloneService {

    private static final int SHADE_JOB_ID = 2512;
    private static final CharDao charDao = (CharDao) SworDaoFactory.getByClass(Char.class);

    private CharacterCloneService() {
    }

    public static Char cloneAsShade(Account account, Char source, String newName) {
        if (account == null || source == null || newName == null || newName.isBlank()) {
            throw new IllegalArgumentException("Account, source character, and new name are required.");
        }
        if (!account.hasCharacter(source.getId()) && account.getCurrentChr() != source) {
            throw new IllegalArgumentException("The source character does not belong to this account.");
        }
        if (account.getCharacters().size() >= ServerConstants.MAX_CHARACTERS) {
            throw new IllegalStateException("This account has reached the character limit.");
        }
        if (!GameConstants.isValidName(newName) || ForbiddenWordsData.isForbiddenIGN(newName)) {
            throw new IllegalArgumentException("The requested character name is invalid or forbidden.");
        }
        if (account.getCharByName(newName) != null) {
            throw new IllegalArgumentException("A character with that name already exists on this account.");
        }
        if (charDao.getByNameAndWorld(newName, account.getWorldId()) != null) {
            throw new IllegalArgumentException("That character name is already in use in this world.");
        }

        // Ensure the complete equipment catalog is available when resolving the
        // equivalent Shade Knuckle and Fox Marble by level/set.
        Map<Integer, EquipItemInfo> allEquipInfo = ItemData.loadAllEquipFromFile();
        if (allEquipInfo == null || allEquipInfo.isEmpty()) {
            throw new IllegalStateException("Could not load the equipment catalog; clone cancelled before saving.");
        }

        var sourceStat = source.getAvatarData().getCharacterStat();
        CoreAura previousCoreAura = account.getCoreAura();

        Char clone = new Char(account, newName, 0, 0, SHADE_JOB_ID, (short) 0,
                (byte) sourceStat.getGender(), (byte) sourceStat.getSkin(), sourceStat.getFace(),
                sourceStat.getHair(), new int[0]);

        // Char's normal constructor replaces the account's CoreAura. Character creation
        // must not change this account-wide value.
        account.setCoreAura(previousCoreAura);

        // The constructor does not attach the DEC inventory to its owning Char.
        clone.setDecInventory(clone.getDecInventory());

        AvatarLook copiedLook = source.getAvatarData().getAvatarLook().deepCopy();
        copiedLook.setJob(SHADE_JOB_ID);
        clone.getAvatarData().setAvatarLook(copiedLook);

        clone.setUserId(source.getUserId());
        clone.setBonusFinalDamage(source.getBonusFinalDamage());

        // Initialise Shade's normal base creation stats while the new character is
        // still level 1. This mirrors LoginHandler's creation flow and avoids triggering
        // level-based quest logic before the clone is saved.
        Job shadeJob = JobManager.getJobById((short) SHADE_JOB_ID, clone);
        shadeJob.setCharCreationStats(clone);

        var cloneStat = clone.getAvatarData().getCharacterStat();
        cloneStat.setGender(sourceStat.getGender());
        cloneStat.setSkin(sourceStat.getSkin());
        cloneStat.setFace(sourceStat.getFace());
        cloneStat.setHair(sourceStat.getHair());
        cloneStat.setLevel(sourceStat.getLevel());
        cloneStat.setPrevLevel(sourceStat.getLevel());
        int[] shadeHpMpPerLevel = GameConstants.getHpMpPerLevel((short) SHADE_JOB_ID);
        int levelGrowth = Math.max(0, sourceStat.getLevel() - 1);
        int shadeMaxHp = 50 + levelGrowth * shadeHpMpPerLevel[0];
        int shadeMaxMp = 50 + levelGrowth * shadeHpMpPerLevel[1];
        cloneStat.setMaxHp(shadeMaxHp);
        cloneStat.setHp(shadeMaxHp);
        cloneStat.setMaxMp(shadeMaxMp);
        cloneStat.setMp(shadeMaxMp);
        cloneStat.setCharismaExp(sourceStat.getCharismaExp());
        cloneStat.setInsightExp(sourceStat.getInsightExp());
        cloneStat.setWillExp(sourceStat.getWillExp());
        cloneStat.setCraftExp(sourceStat.getCraftExp());
        cloneStat.setSenseExp(sourceStat.getSenseExp());
        cloneStat.setCharmExp(sourceStat.getCharmExp());
        cloneStat.setNonCombatStatDayLimit(copyTraitDayLimit(sourceStat.getNonCombatStatDayLimit()));

        // The creation routine gives starter potions. The clone should receive only
        // the source character's selected inventories, so clear those starter items.
        for (Inventory inventory : clone.getInventories()) {
            inventory.getItems().clear();
        }

        copyInventory(source, clone, InvType.EQUIPPED);
        copyInventory(source, clone, InvType.EQUIP);
        copyInventory(source, clone, InvType.CONSUME);
        copyInventory(source, clone, InvType.ETC);
        copyInventory(source, clone, InvType.INSTALL);
        copyInventory(source, clone, InvType.DEC);

        // Keep all skill and progression managers fresh and empty.
        clone.setSkills(new HashSet<>());
        clone.setMatrixRecords(new HashSet<>());
        clone.setHyperStatsManager(new HyperStatsManager());
        clone.getHyperStatsManager().setHyperStatSkills(new ArrayList<>());

        // Fresh character defaults, matching the normal character-creation flow.
        clone.setFuncKeyMap(new ArrayList<>(List.of(FuncKeyMap.getDefaultMapping(0))));
        clone.setQuickslotKeys(Arrays.asList(42, 82, 71, 73, 29, 83, 79, 81, 2, 3, 4, 5, 16, 17, 18, 19, 6, 7, 8, 9, 20,
                30, 31, 32, 10, 11, 33, 34, 37, 38, 49, 50));
        clone.setLocation(ServerConstants.MAX_CHARACTERS);

        // First save creates the character and all independent inventory/item rows.
        charDao.saveOrUpdate(account, clone);
        if (clone.getId() == 0) {
            throw new IllegalStateException("The character record was not created; check the server log.");
        }

        cloneStat.setCharacterId(clone.getId());
        cloneStat.setCharacterIdForLog(clone.getId());
        cloneStat.setWorldIdForLog(account.getWorldId());

        // The constructor already assigned the account. Add directly to the character
        // collection so Account.addCharacter() does not rebind the shared trunk to this
        // newly created character while the source character is still online.
        account.getCharacters().add(clone);
        charDao.saveOrUpdate(clone);

        verifyPersistedClone(account, source, clone);
        return clone;
    }

    private static void verifyPersistedClone(Account account, Char source, Char clone) {
        Char persisted = charDao.getByNameAndWorld(clone.getName(), account.getWorldId());
        if (persisted == null || persisted.getId() != clone.getId()) {
            throw new IllegalStateException("The new character could not be reloaded after saving. Check the database before retrying.");
        }
        if (persisted.getAvatarData().getCharacterStat().getCharacterId() != persisted.getId()
                || persisted.getJob() != SHADE_JOB_ID || persisted.getLevel() != source.getLevel()
                || persisted.getBonusFinalDamage() != source.getBonusFinalDamage()) {
            throw new IllegalStateException("The saved character did not retain its requested class, level, or final damage value.");
        }

        for (InvType type : Arrays.asList(InvType.EQUIPPED, InvType.EQUIP, InvType.CONSUME,
                InvType.ETC, InvType.INSTALL, InvType.DEC)) {
            int expected = clone.getInventoryByType(type).getItems().size();
            int actual = persisted.getInventoryByType(type).getItems().size();
            if (actual != expected) {
                throw new IllegalStateException("The saved " + type + " inventory did not reload with the expected item count.");
            }
        }

        if (!persisted.getCashInventory().getItems().isEmpty()
                || !persisted.getSkills().isEmpty()
                || !persisted.getMatrixRecords().isEmpty()
                || !persisted.getHyperStatsManager().getHyperStatSkills().isEmpty()) {
            throw new IllegalStateException("The saved character contains data that was supposed to start empty.");
        }
    }

    private static void copyInventory(Char source, Char destination, InvType type) {
        Inventory sourceInventory = source.getInventoryByType(type);
        Inventory destinationInventory = destination.getInventoryByType(type);
        if (sourceInventory == null || destinationInventory == null) {
            return;
        }

        destinationInventory.setSlots(sourceInventory.getSlots());
        for (Item sourceItem : sourceInventory.getItems()) {
            Item copiedItem;
            if (sourceItem instanceof Equip) {
                Equip sourceEquip = (Equip) sourceItem;
                Equip copiedEquip = createShadeEquipCopy(sourceEquip, type);
                convertShadeEquipStats(sourceEquip, copiedEquip);
                copiedItem = copiedEquip;
            } else {
                copiedItem = sourceItem.deepCopy();
            }
            destinationInventory.addItem(copiedItem);
        }

        if (destinationInventory.getItems().size() != sourceInventory.getItems().size()) {
            throw new IllegalStateException("Could not copy every item in the " + type + " inventory.");
        }
    }


    /**
     * Copies an equip, replacing Shade's class-specific weapon, secondary, and
     * emblem with compatible item IDs. All other equipment retains its original ID.
     */
    private static Equip createShadeEquipCopy(Equip source, InvType inventoryType) {
        int replacementItemId = source.getItemId();

        // Only equipped-slot items are class-slot replacements. Items sitting in
        // the normal Equip inventory are copied exactly as they were.
        if (inventoryType == InvType.EQUIPPED) {
            if (source.getBagIndex() == BodyPart.Weapon.getVal()) {
                replacementItemId = findShadeWeaponId(source);
            } else if (source.getBagIndex() == BodyPart.Shield.getVal()) {
                replacementItemId = findShadeSecondaryId(source);
            } else if ((source.getBagIndex() == BodyPart.Emblem.getVal()
                    || source.getBagIndex() == BodyPart.Emblem_OLD.getVal())
                    && ItemConstants.isEmblem(source.getItemId())) {
                replacementItemId = getShadeEmblemId(source.getItemId());
            }
        }

        if (replacementItemId == source.getItemId()) {
            return source.deepCopy();
        }

        Equip replacement = ItemData.getEquipDeepCopy(replacementItemId, false);
        if (replacement == null) {
            throw new IllegalStateException("Could not load Shade replacement item " + replacementItemId
                    + " for source item " + source.getItemId() + ". Clone cancelled before saving.");
        }

        // Retain the source item's identity/ownership metadata, but keep the
        // replacement item's native base stats and item ID.
        replacement.setBagIndex(source.getBagIndex());
        replacement.setQuantity(source.getQuantity());
        replacement.setOwner(source.getOwner());
        replacement.setDateExpire(source.getDateExpire() == null ? null : source.getDateExpire().deepCopy());
        replacement.setInvType(source.getInvType());
        replacement.setType(source.getType());
        replacement.setCash(source.isCash());
        replacement.setSerialNumber(source.getSerialNumber());
        replacement.setTitle(source.getTitle());
        replacement.setPrevBonusExpRate(source.getPrevBonusExpRate());
        replacement.setDurability(source.getDurability());
        replacement.setDurabilityMax(source.getDurabilityMax());
        replacement.setiReduceReq(source.getiReduceReq());
        replacement.setCuttable(source.getCuttable());
        replacement.setHyperUpgrade(source.getHyperUpgrade());
        replacement.setItemState(source.getItemState());
        replacement.setSpecialGrade(source.getSpecialGrade());
        replacement.setTradeBlock(source.isTradeBlock());
        replacement.setEquipTradeBlock(source.isEquipTradeBlock());

        // This transfers potential, bonus potential, sockets, soul, flames,
        // scrolling, Star Force count, and the corresponding upgrade stat deltas.
        // copyScrollStatsFrom calculates the source's upgrade delta relative to its
        // own base item, then applies that delta to the replacement's native base.
        replacement.copySecondaryStatsFrom(source);
        return replacement;
    }

    private static int findShadeSecondaryId(Equip source) {
        EquipItemInfo sourceInfo = ItemData.getEquipInfoById(source.getItemId());
        return findShadeEquivalentId(source, sourceInfo, itemId -> itemId / 100 == 13531,
                "Shade secondary");
    }

    private static int findShadeWeaponId(Equip source) {
        EquipItemInfo sourceInfo = ItemData.getEquipInfoById(source.getItemId());
        return findShadeEquivalentId(source, sourceInfo, itemId -> itemId / 10000 == 148,
                "Shade Knuckle");
    }

    private static int findShadeEquivalentId(Equip source, EquipItemInfo sourceInfo,
                                             java.util.function.IntPredicate itemIdFilter, String description) {
        if (sourceInfo == null) {
            throw new IllegalStateException("Could not read equipment data for source item "
                    + source.getItemId() + ". Clone cancelled before saving.");
        }

        List<EquipItemInfo> sameLevel = ItemData.getEquips().values().stream()
                .filter(candidate -> itemIdFilter.test(candidate.getItemId()))
                .filter(candidate -> candidate.getrLevel() == sourceInfo.getrLevel())
                .toList();

        // Prefer the matching set piece. If this is a custom/unset weapon, use
        // the candidate whose native attack is closest to the source weapon's
        // native attack, which is a better tier match than item ID ordering.
        List<EquipItemInfo> candidates = sameLevel.stream()
                .filter(candidate -> candidate.getSetItemID() == sourceInfo.getSetItemID())
                .toList();
        if (candidates.isEmpty()) {
            candidates = sameLevel;
        }

        if (candidates.isEmpty()) {
            throw new IllegalStateException("Could not find a " + description
                    + " matching source item " + source.getItemId()
                    + " (required level " + sourceInfo.getrLevel()
                    + ", set ID " + sourceInfo.getSetItemID()
                    + "). Clone cancelled before saving.");
        }

        int closestAttackDifference = candidates.stream()
                .mapToInt(candidate -> Math.abs(candidate.getiPad() - sourceInfo.getiPad()))
                .min().orElse(Integer.MAX_VALUE);
        List<Integer> bestMatches = candidates.stream()
                .filter(candidate -> Math.abs(candidate.getiPad() - sourceInfo.getiPad()) == closestAttackDifference)
                .map(EquipItemInfo::getItemId)
                .toList();

        if (bestMatches.size() != 1) {
            throw new IllegalStateException("Could not uniquely identify a " + description
                    + " matching source item " + source.getItemId()
                    + " (required level " + sourceInfo.getrLevel()
                    + ", set ID " + sourceInfo.getSetItemID()
                    + ", base attack " + sourceInfo.getiPad() + "). Best candidates: "
                    + bestMatches + ". Clone cancelled before saving.");
        }
        return bestMatches.get(0);
    }

    /**
     * Mitra's Rage emblems are class-specific. Shade is a Pirate, so use the
     * Pirate version. Other emblem families are not class-specific in this
     * mapping and retain their original ID.
     */
    private static int getShadeEmblemId(int sourceItemId) {
        if (sourceItemId >= 1190555 && sourceItemId <= 1190559) {
            return 1190559; // Mitra's Rage: Pirate
        }
        return sourceItemId;
    }

    /**
     * Converts only the source class's primary/secondary stat rolls for Shade.
     * The original item is never modified; this method operates on the copied Equip.
     */
    private static void convertShadeEquipStats(Equip source, Equip copied) {
        // Shade uses STR as primary and DEX as secondary. The source character is
        // DEX-primary / STR-secondary, so exchange only the two flame stat fields.
        short sourceStr = copied.getfSTR();
        copied.setfSTR(copied.getfDEX());
        copied.setfDEX(sourceStr);

        // The client uses exGradeOption to determine which green flame lines
        // to display. Swapping the stored stat totals alone is not sufficient:
        // the encoded flame roll types must be swapped as well.
        copied.setExGradeOption(swapShadeFlameOptionTypes(copied.getExGradeOption()));

        // Potential option index 6 is the anvil/display option, not a rolled line.
        List<Integer> options = new ArrayList<>(copied.getOptions());
        for (int i = 0; i < Math.min(6, options.size()); i++) {
            int optionId = options.get(i);
            if (optionId == 0) {
                continue;
            }

            ItemOption option = ItemData.getItemOptionById(optionId);
            if (option == null || !hasDexPercentToConvert(option)) {
                continue;
            }

            int shadeOptionId = findShadePotentialOption(option);
            if (shadeOptionId == 0) {
                throw new IllegalStateException("Could not find a matching STR% potential for option "
                        + optionId + " on item " + source.getItemId()
                        + ". Clone cancelled before saving; the source character was not changed.");
            }
            options.set(i, shadeOptionId);
        }
        copied.setOptions(options);
    }

    /**
     * Swaps DEX-based flame roll identities to their STR-based equivalents.
     * exGradeOption stores up to four [type, tier] pairs in base-1000 chunks.
     * The client reads these identities for the green flame tooltip lines.
     */
    private static long swapShadeFlameOptionTypes(long exGradeOption) {
        long converted = 0;
        long remaining = exGradeOption;
        long placeValue = 1;

        for (int i = 0; i < 4 && remaining > 0; i++) {
            int encoded = (int) (remaining % 1000);
            remaining /= 1000;

            int type = encoded / 10;
            int tier = encoded % 10;
            int swappedType = switch (type) {
                case 0 -> 1; // STR -> DEX
                case 1 -> 0; // DEX -> STR
                case 5 -> 7; // STR+INT -> DEX+INT
                case 6 -> 8; // STR+LUK -> DEX+LUK
                case 7 -> 5; // DEX+INT -> STR+INT
                case 8 -> 6; // DEX+LUK -> STR+LUK
                default -> type; // dual STR+DEX and unrelated rolls stay unchanged
            };

            converted += (swappedType * 10L + tier) * placeValue;
            placeValue *= 1000;
        }

        // Preserve any unexpected higher-order data rather than discarding it.
        if (remaining > 0) {
            converted += remaining * placeValue;
        }
        return converted;
    }

    private static boolean hasDexPercentToConvert(ItemOption option) {
        return option.getStatValuesPerLevel().values().stream().anyMatch(values -> {
            if (!values.containsKey(BaseStat.dexR)) {
                return false;
            }

            // All-stat potentials are loaded as four separate percentage stats
            // (STR%, DEX%, INT%, LUK%). They contain dexR too, but must remain
            // untouched when cloning a DEX character to Shade.
            boolean isAllStat = values.containsKey(BaseStat.allStatR)
                    || (values.containsKey(BaseStat.strR)
                    && values.containsKey(BaseStat.intR)
                    && values.containsKey(BaseStat.lukR));
            return !isAllStat;
        });
    }

    /**
     * Finds the same potential line with DEX% replaced by STR%, retaining grade,
     * option type, required level, all other stats, and miscellaneous values.
     */
    private static int findShadePotentialOption(ItemOption source) {
        ItemGrade sourceGrade = ItemGrade.getGradeByOption(source.getId());

        return ItemData.getItemOptions().values().stream()
                .filter(candidate -> candidate.getId() != source.getId())
                .filter(candidate -> candidate.getReqLevel() == source.getReqLevel())
                .filter(candidate -> ItemGrade.getGradeByOption(candidate.getId()) == sourceGrade)
                .filter(candidate -> matchesShadeStatValues(source, candidate))
                .filter(candidate -> candidate.getMiscValuesPerLevel().equals(source.getMiscValuesPerLevel()))
                .mapToInt(ItemOption::getId)
                .min()
                .orElse(0);
    }

    private static boolean matchesShadeStatValues(ItemOption source, ItemOption candidate) {
        Map<Integer, Map<BaseStat, Double>> converted = new HashMap<>();
        for (Map.Entry<Integer, Map<BaseStat, Double>> levelEntry : source.getStatValuesPerLevel().entrySet()) {
            Map<BaseStat, Double> stats = new HashMap<>(levelEntry.getValue());
            Double dexPercent = stats.remove(BaseStat.dexR);
            if (dexPercent != null) {
                stats.merge(BaseStat.strR, dexPercent, Double::sum);
            }
            converted.put(levelEntry.getKey(), stats);
        }
        return converted.equals(candidate.getStatValuesPerLevel());
    }

    private static NonCombatStatDayLimit copyTraitDayLimit(NonCombatStatDayLimit source) {
        if (source == null) {
            return new NonCombatStatDayLimit((short) 0, (short) 0, (byte) 0,
                    (short) 0, (short) 0, (short) 0, (short) 0, FileTime.fromType(FileTime.Type.ZERO_TIME));
        }

        FileTime lastUpdate = source.getLastUpdateCharmByCashPR();
        return new NonCombatStatDayLimit(
                source.getCharisma(),
                source.getCharm(),
                source.getCharmByCashPR(),
                source.getInsight(),
                source.getWill(),
                source.getCraft(),
                source.getSense(),
                lastUpdate == null ? null : lastUpdate.deepCopy()
        );
    }
}
