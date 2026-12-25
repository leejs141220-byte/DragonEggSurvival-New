package dev.dragoneggsurvival;

import org.bukkit.Bukkit;
import io.papermc.paper.event.world.WorldGameRuleChangeEvent;
import org.bukkit.GameRules;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Dragon Egg Survival - Paper 26.3
 * Main class only. The command "des" must be declared in plugin.yml.
 * Compile with Java 25 and Paper API 26.3.
 */
public final class DragonEggSurvivalPlugin extends JavaPlugin implements Listener {

    private static final String ADMIN_PERMISSION = "dragoneggsurvival.admin";
    private static final long TICKS_PER_MINECRAFT_DAY = 24_000L;
    private static final long GAME_LENGTH_DAYS = 100L;
    private static final long GAME_LENGTH_TICKS = TICKS_PER_MINECRAFT_DAY * GAME_LENGTH_DAYS;
    private static final long FOOTPRINT_LIFETIME_TICKS = 5L * TICKS_PER_MINECRAFT_DAY;
    private static final int MAX_FOOTPRINTS = 100_000;
    private static final double FOOTPRINT_VIEW_DISTANCE = 48.0;
    private static final int FOOTPRINT_CHUNK_RADIUS = 3;

    private NamespacedKey officialEggKey;
    private NamespacedKey upgradeTemplateKey;
    private NamespacedKey grindstoneResultKey;
    private NamespacedKey convertedMaterialKey;
    private NamespacedKey upgradeRecipeKey;
    private String eggOwnerName;

    private static final double DEFAULT_WORLD_BORDER_SIZE = 1000.0;

    private EggState eggState = EggState.NONE;
    private UUID eggOwner;
    private UUID placedWorld;
    private int placedX;
    private int placedY;
    private int placedZ;

    private final Set<String> protectedBeacons = new HashSet<>();

    /* Both counters advance only while the server is running. */
    private long activeTicks;
    private long gameTicks;
    private boolean gameStarted;
    private boolean gameEnded;

    /* LinkedHashMap lets the oldest footprint be removed when the cap is reached. */
    private final LinkedHashMap<FootprintKey, Footprint> footprints = new LinkedHashMap<>();
    private final Map<ChunkKey, Set<FootprintKey>> footprintsByChunk = new HashMap<>();

    private enum EggState {
        NONE,
        CARRIED,
        PLACED,
        DROPPED
    }

    private record FootprintKey(UUID worldId, int x, int y, int z) {
        String storageKey() {
            return worldId + "|" + x + "|" + y + "|" + z;
        }

        static FootprintKey fromStorageKey(String value) {
            String[] parts = value.split("\\|", -1);
            if (parts.length != 4) {
                throw new IllegalArgumentException("Invalid footprint key: " + value);
            }
            return new FootprintKey(
                    UUID.fromString(parts[0]),
                    Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]),
                    Integer.parseInt(parts[3])
            );
        }

        ChunkKey chunkKey() {
            return new ChunkKey(worldId, x >> 4, z >> 4);
        }
    }

    private record ChunkKey(UUID worldId, int x, int z) { }

    private static final class Footprint {
        private long expiresAt;
        private float yaw;

        private Footprint(long expiresAt, float yaw) {
            this.expiresAt = expiresAt;
            this.yaw = yaw;
        }
    }

    @Override
    public void onEnable() {
        officialEggKey = new NamespacedKey(this, "official_dragon_egg");
        upgradeTemplateKey = new NamespacedKey(this, "dragon_upgrade_template");
        grindstoneResultKey = new NamespacedKey(this, "grindstone_result");
        convertedMaterialKey = new NamespacedKey(this, "converted_material");
        upgradeRecipeKey = new NamespacedKey(this, "dragon_upgrade_template_recipe");
        registerUpgradeTemplateRecipe();

        loadSavedData();
        applyServerRulesToAllWorlds();
        applyConfiguredWorldBorder();
        Bukkit.getPluginManager().registerEvents(this, this);

        if (getCommand("des") != null) {
            getCommand("des").setExecutor(this);
        } else {
            getLogger().severe("plugin.yml에 'des' 명령어가 없습니다. /des 명령어가 작동하지 않습니다.");
        }

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            activeTicks++;

            if (gameStarted && !gameEnded) {
                gameTicks++;
                if (gameTicks >= GAME_LENGTH_TICKS) {
                    finishGame();
                }
            }

            if (activeTicks % 10L == 0L) {
                renderFootprints();
            }
            if (activeTicks % 200L == 0L) {
                removeExpiredFootprints();
                applyServerRulesToAllWorlds();
            }
            if (activeTicks % 1200L == 0L) {
                saveSavedData();
            }
        }, 1L, 1L);

        getLogger().info("Dragon Egg Survival is enabled for Paper 26.3.");
        getLogger().info("새 월드의 시드는 Dawn/Paper 서버 생성 단계에서 랜덤으로 설정해야 합니다.");
        getLogger().info("네더 요새와 엔드 지형이 특정 범위 안에 생성되는지는 시드 확인 또는 월드 사전 탐색이 필요합니다.");
    }

    @Override
    public void onDisable() {
        saveSavedData();
        getLogger().info("Dragon Egg Survival data saved.");
    }

    // ---------------------------------------------------------------------
    // 3x3 crafting-table recipe for the Dragon Upgrade Template
    // N D N
    // G B G
    // R   R
    // ---------------------------------------------------------------------

    private void registerUpgradeTemplateRecipe() {
        Bukkit.removeRecipe(upgradeRecipeKey);
        ShapedRecipe recipe = new ShapedRecipe(upgradeRecipeKey, createUpgradeTemplate());
        recipe.shape("NDN", "GBG", "R R");
        recipe.setIngredient('N', Material.NETHERRACK);
        recipe.setIngredient('D', Material.DIAMOND);
        recipe.setIngredient('G', Material.GOLD_INGOT);
        recipe.setIngredient('B', Material.GOLD_BLOCK);
        recipe.setIngredient('R', Material.BLAZE_ROD);
        Bukkit.addRecipe(recipe);

        for (Player online : Bukkit.getOnlinePlayers()) {
            online.discoverRecipe(upgradeRecipeKey);
        }
    }

    // ---------------------------------------------------------------------
    // Items
    // ---------------------------------------------------------------------

    private ItemStack createOfficialEgg() {
        ItemStack egg = new ItemStack(Material.DRAGON_EGG, 1);
        ItemMeta meta = egg.getItemMeta();
        meta.setDisplayName(ChatColor.LIGHT_PURPLE + "공식 드래곤 알");
        meta.setLore(List.of(
                ChatColor.GRAY + "드래곤에그 서바이벌의 공식 알",
                ChatColor.GRAY + "이 알을 소지한 플레이어가 현재 소유자입니다.",
                ChatColor.DARK_PURPLE + "사망 시 알이 떨어집니다."
        ));
        meta.getPersistentDataContainer().set(officialEggKey, PersistentDataType.BYTE, (byte) 1);
        egg.setItemMeta(meta);
        return egg;
    }

    private boolean isOfficialEgg(ItemStack item) {
        if (item == null || item.getType() != Material.DRAGON_EGG || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer()
                .has(officialEggKey, PersistentDataType.BYTE);
    }

    // Return the untouched vanilla Netherite Upgrade Smithing Template.
    // Do not add a custom name, lore, or persistent data: it must remain usable
    // in the normal vanilla smithing-table upgrade recipe.
    private ItemStack createUpgradeTemplate() {
        return new ItemStack(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1);
    }

    // ---------------------------------------------------------------------
    // Saved data
    // ---------------------------------------------------------------------

    private void saveSavedData() {
        getConfig().set("egg.state", eggState.name());
        getConfig().set("egg.owner", eggOwner == null ? null : eggOwner.toString());
        getConfig().set("egg.ownerName", eggOwnerName);
        getConfig().set("egg.placedWorld", placedWorld == null ? null : placedWorld.toString());
        getConfig().set("egg.x", placedX);
        getConfig().set("egg.y", placedY);
        getConfig().set("egg.z", placedZ);

        getConfig().set("game.started", gameStarted);
        getConfig().set("game.ended", gameEnded);
        getConfig().set("game.ticks", gameTicks);
        getConfig().set("server.activeTicks", activeTicks);

        getConfig().set("protectedBeacons", new ArrayList<>(protectedBeacons));
        getConfig().set("footprints.points", null);
        for (Map.Entry<FootprintKey, Footprint> entry : footprints.entrySet()) {
            String path = "footprints.points." + entry.getKey().storageKey();
            getConfig().set(path + ".expiresAt", entry.getValue().expiresAt);
            getConfig().set(path + ".yaw", entry.getValue().yaw);
        }
        saveConfig();
    }

    private void loadSavedData() {
        try {
            eggState = EggState.valueOf(getConfig().getString("egg.state", "NONE"));
        } catch (IllegalArgumentException exception) {
            eggState = EggState.NONE;
            getLogger().warning("저장된 알 상태를 읽을 수 없어 NONE으로 초기화했습니다.");
        }

        eggOwner = parseUuid(getConfig().getString("egg.owner"));
        eggOwnerName = getConfig().getString("egg.ownerName", "");
        if ((eggOwnerName == null || eggOwnerName.isBlank()) && eggOwner != null) {
            eggOwnerName = Bukkit.getOfflinePlayer(eggOwner).getName();
        }
        /* Backward compatibility with the earlier 763-line version (egg.world). */
        placedWorld = parseUuid(getConfig().getString(
                "egg.placedWorld", getConfig().getString("egg.world")));
        placedX = getConfig().getInt("egg.x");
        placedY = getConfig().getInt("egg.y");
        placedZ = getConfig().getInt("egg.z");

        gameStarted = getConfig().getBoolean("game.started", eggState != EggState.NONE);
        gameEnded = getConfig().getBoolean("game.ended", false);
        gameTicks = Math.max(0L, getConfig().getLong("game.ticks", 0L));
        activeTicks = Math.max(0L, getConfig().getLong(
                "server.activeTicks", getConfig().getLong("footprints.activeTicks", 0L)));

        protectedBeacons.clear();
        List<String> savedBeacons = getConfig().getStringList("protectedBeacons");
        if (savedBeacons.isEmpty()) {
            savedBeacons = getConfig().getStringList("beacons");
        }
        protectedBeacons.addAll(savedBeacons);
        footprints.clear();
        footprintsByChunk.clear();

        ConfigurationSection pointSection = getConfig().getConfigurationSection("footprints.points");
        if (pointSection != null) {
            for (String storedKey : pointSection.getKeys(false)) {
                try {
                    FootprintKey key;
                    long expiry;
                    float yaw;
                    String path = "footprints.points." + storedKey;
                    ConfigurationSection currentPoint = pointSection.getConfigurationSection(storedKey);
                    if (currentPoint != null) {
                        /* New format: one section containing expiry and direction. */
                        key = FootprintKey.fromStorageKey(storedKey);
                        expiry = currentPoint.getLong("expiresAt", 0L);
                        yaw = (float) currentPoint.getDouble("yaw", 0.0);
                    } else {
                        /* Old format from the 763-line file: UUID:x:y:z -> expiry. */
                        key = parseLegacyFootprintKey(storedKey);
                        expiry = getConfig().getLong(path, 0L);
                        yaw = (float) getConfig().getDouble(
                                "footprints.directions." + storedKey, 0.0);
                    }
                    if (expiry > activeTicks) {
                        addFootprintToIndexes(key, new Footprint(expiry, yaw));
                    }
                } catch (IllegalArgumentException exception) {
                    getLogger().warning("잘못된 발자국 데이터를 건너뜁니다: " + storedKey);
                }
            }
        }

        if (footprints.size() > MAX_FOOTPRINTS) {
            while (footprints.size() > MAX_FOOTPRINTS) {
                FootprintKey oldest = footprints.keySet().iterator().next();
                removeFootprint(oldest);
            }
        }
    }

    private FootprintKey parseLegacyFootprintKey(String value) {
        String[] parts = value.split(":", -1);
        if (parts.length != 4) {
            throw new IllegalArgumentException("Invalid legacy footprint key: " + value);
        }
        return new FootprintKey(UUID.fromString(parts[0]),
                Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
    }

    private UUID parseUuid(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            getLogger().warning("잘못된 UUID 저장값을 무시합니다: " + value);
            return null;
        }
    }

    // ---------------------------------------------------------------------
    // Egg state and ownership
    // ---------------------------------------------------------------------

    private boolean giveOfficialEgg(Player player) {
        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(createOfficialEgg());
        if (!leftovers.isEmpty()) {
            return false;
        }
        return true;
    }

    private void setOwner(Player player) {
        /* Remove forged/duplicated marked eggs from other online inventories. */
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!online.getUniqueId().equals(player.getUniqueId())) {
                removeOfficialEggFromInventory(online);
            }
        }
        eggOwner = player.getUniqueId();
        eggOwnerName = player.getName();
        eggState = EggState.CARRIED;
        clearPlacedLocation();
        saveSavedData();
    }

    private void clearPlacedLocation() {
        placedWorld = null;
        placedX = 0;
        placedY = 0;
        placedZ = 0;
    }

    private boolean playerHasOfficialEgg(Player player) {
        PlayerInventory inventory = player.getInventory();
        for (ItemStack item : inventory.getStorageContents()) {
            if (isOfficialEgg(item)) {
                return true;
            }
        }
        return isOfficialEgg(inventory.getItemInOffHand());
    }

    private void removeOfficialEggFromInventory(Player player) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] storage = inventory.getStorageContents();
        for (int slot = 0; slot < storage.length; slot++) {
            if (isOfficialEgg(storage[slot])) {
                storage[slot] = null;
            }
        }
        inventory.setStorageContents(storage);
        if (isOfficialEgg(inventory.getItemInOffHand())) {
            inventory.setItemInOffHand(null);
        }
    }

    private boolean isOfficialEggBlock(Block block) {
        return eggState == EggState.PLACED
                && placedWorld != null
                && block.getType() == Material.DRAGON_EGG
                && block.getWorld().getUID().equals(placedWorld)
                && block.getX() == placedX
                && block.getY() == placedY
                && block.getZ() == placedZ;
    }

    private String beaconKey(Location location) {
        return location.getWorld().getUID() + ":"
                + location.getBlockX() + ":"
                + location.getBlockY() + ":"
                + location.getBlockZ();
    }

    private boolean isProtectedBeacon(Block block) {
        return block.getType() == Material.BEACON
                && protectedBeacons.contains(beaconKey(block.getLocation()));
    }

    private boolean isProtectedBlock(Block block) {
        return isOfficialEggBlock(block) || isProtectedBeacon(block);
    }

    private void placeProtectedBeacon(Location deathLocation) {
        World world = deathLocation.getWorld();
        if (world == null) {
            getLogger().warning("사망 월드를 찾지 못해 보호 비콘을 설치하지 못했습니다.");
            return;
        }

        int baseX = deathLocation.getBlockX();
        int baseY = Math.max(world.getMinHeight(),
                Math.min(deathLocation.getBlockY(), world.getMaxHeight() - 1));
        int baseZ = deathLocation.getBlockZ();
        Block target = null;

        // Prefer the exact death block, then search nearby without replacing solid player builds.
        for (int radius = 0; radius <= 2 && target == null; radius++) {
            for (int dy = 0; dy <= 12 && target == null; dy++) {
                for (int dx = -radius; dx <= radius && target == null; dx++) {
                    for (int dz = -radius; dz <= radius && target == null; dz++) {
                        if (radius > 0 && Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                            continue;
                        }
                        int[] ys = dy == 0 ? new int[]{baseY} : new int[]{baseY + dy, baseY - dy};
                        for (int y : ys) {
                            if (y < world.getMinHeight() || y >= world.getMaxHeight()) {
                                continue;
                            }
                            Block candidate = world.getBlockAt(baseX + dx, y, baseZ + dz);
                            if (candidate.getType().isAir() || candidate.isPassable()) {
                                target = candidate;
                                break;
                            }
                        }
                    }
                }
            }
        }

        // In an entirely enclosed location, place at the nearest valid vertical space.
        if (target == null) {
            for (int dy = 1; dy < 32 && target == null; dy++) {
                int up = baseY + dy;
                int down = baseY - dy;
                if (up < world.getMaxHeight()) {
                    Block candidate = world.getBlockAt(baseX, up, baseZ);
                    if (candidate.getType().isAir() || candidate.isPassable()) target = candidate;
                }
                if (target == null && down >= world.getMinHeight()) {
                    Block candidate = world.getBlockAt(baseX, down, baseZ);
                    if (candidate.getType().isAir() || candidate.isPassable()) target = candidate;
                }
            }
        }

        if (target == null) {
            getLogger().severe("사망 위치 주변에 비콘을 설치할 빈 공간을 찾지 못했습니다.");
            return;
        }

        target.setType(Material.BEACON, false);
        protectedBeacons.add(beaconKey(target.getLocation()));
        saveSavedData();
        Bukkit.broadcastMessage(ChatColor.GOLD + "[보호 비콘] " + ChatColor.WHITE
                + "사망 위치에 파괴할 수 없는 보호 비콘이 생성되었습니다.");
    }

    // ---------------------------------------------------------------------
    // Egg placement, recovery, death and pickup
    // ---------------------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onEggPlace(BlockPlaceEvent event) {
        if (!isOfficialEgg(event.getItemInHand())) {
            return;
        }
        Player player = event.getPlayer();
        Block block = event.getBlockPlaced();

        if (eggState != EggState.CARRIED || eggOwner == null
                || !eggOwner.equals(player.getUniqueId())) {
            event.setCancelled(true);
            player.sendMessage(ChatColor.RED + "현재 공식 드래곤 알 소유자만 알을 설치할 수 있습니다.");
            return;
        }
        if (block.getType() != Material.DRAGON_EGG) {
            return;
        }

        placedWorld = block.getWorld().getUID();
        placedX = block.getX();
        placedY = block.getY();
        placedZ = block.getZ();
        eggState = EggState.PLACED;
        saveSavedData();
        player.sendMessage(ChatColor.LIGHT_PURPLE + "공식 드래곤 알을 설치했습니다. 빈손으로 우클릭하면 다시 회수할 수 있습니다.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onOfficialEggInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || !isOfficialEggBlock(block)) {
            return;
        }

        /* Prevent vanilla dragon-egg teleport/break behaviour. */
        event.setCancelled(true);
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        if (gameEnded) {
            player.sendMessage(ChatColor.RED + "100일 생존 게임이 종료되어 드래곤 알을 더 이상 이동할 수 없습니다.");
            return;
        }
        if (player.getInventory().getItemInMainHand().getType() != Material.AIR) {
            player.sendMessage(ChatColor.YELLOW + "빈손으로 공식 드래곤 알을 우클릭해야 회수할 수 있습니다.");
            return;
        }

        if (!giveOfficialEgg(player)) {
            player.sendMessage(ChatColor.RED + "인벤토리에 빈 공간을 만든 뒤 다시 회수해 주세요.");
            return;
        }
        block.setType(Material.AIR, false);
        setOwner(player);
        player.sendMessage(ChatColor.LIGHT_PURPLE + "드래곤 알의 소유권을 획득했습니다!");
        Bukkit.broadcastMessage(ChatColor.LIGHT_PURPLE + "[드래곤 알] "
                + ChatColor.WHITE + player.getName() + "님이 공식 드래곤 알을 회수했습니다.");
    }

    @EventHandler(ignoreCancelled = true)
    public void onOfficialEggPickup(EntityPickupItemEvent event) {
        Item item = event.getItem();
        if (!isOfficialEgg(item.getItemStack())) {
            return;
        }
        if (gameEnded || eggState != EggState.DROPPED) {
            event.setCancelled(true);
            return;
        }

        Entity entity = event.getEntity();
        if (!(entity instanceof Player player)) {
            event.setCancelled(true);
            return;
        }

        /* Verify next tick that Bukkit actually moved the item into the inventory. */
        Bukkit.getScheduler().runTask(this, () -> {
            if (!player.isOnline() || item.isValid() || !playerHasOfficialEgg(player)) {
                return;
            }
            if (gameEnded) {
                removeOfficialEggFromInventory(player);
                player.sendMessage(ChatColor.RED + "100일 생존 게임이 종료되어 공식 알을 더 이상 획득할 수 없습니다.");
                return;
            }
            setOwner(player);
            player.sendMessage(ChatColor.LIGHT_PURPLE + "드래곤 알의 새로운 소유자가 되었습니다!");
            Bukkit.broadcastMessage(ChatColor.LIGHT_PURPLE + "[드래곤 알] "
                    + ChatColor.WHITE + player.getName() + "님이 드래곤 알을 획득했습니다!");
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onOwnerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (gameEnded || eggState != EggState.CARRIED || eggOwner == null
                || !eggOwner.equals(player.getUniqueId())) {
            return;
        }

        boolean inInventory = playerHasOfficialEgg(player);
        boolean inDeathDrops = event.getDrops().stream().anyMatch(this::isOfficialEgg);
        if (!inInventory && !inDeathDrops) {
            return;
        }

        removeOfficialEggFromInventory(player);
        event.getDrops().removeIf(this::isOfficialEgg);
        Item droppedEgg = player.getWorld().dropItemNaturally(player.getLocation(), createOfficialEgg());
        droppedEgg.setPickupDelay(20);

        eggOwner = null;
        eggOwnerName = null;
        eggState = EggState.DROPPED;
        clearPlacedLocation();
        placeProtectedBeacon(player.getLocation());
        saveSavedData();

        Bukkit.broadcastMessage(ChatColor.LIGHT_PURPLE + "[드래곤 알 서바이벌] "
                + ChatColor.WHITE + player.getName() + "님이 사망하여 드래곤 알을 떨어뜨렸습니다. "
                + ChatColor.LIGHT_PURPLE + "다른 플레이어가 알을 획득하면 소유권이 이전됩니다.");
    }

    @EventHandler(ignoreCancelled = true)
    public void onManualEggDrop(PlayerDropItemEvent event) {
        if (isOfficialEgg(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "공식 드래곤 알은 직접 버릴 수 없습니다. 사망하면 바닥에 떨어집니다.");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onOfficialEggDespawn(ItemDespawnEvent event) {
        if (isOfficialEgg(event.getEntity().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onOfficialEggDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Item item && isOfficialEgg(item.getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onOfficialEggMerge(ItemMergeEvent event) {
        if (isOfficialEgg(event.getEntity().getItemStack())
                || isOfficialEgg(event.getTarget().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHopperPickupOfficialEgg(InventoryPickupItemEvent event) {
        if (isOfficialEgg(event.getItem().getItemStack())) {
            event.setCancelled(true);
        }
    }

    // ---------------------------------------------------------------------
    // Unbreakable death beacons and protected placed egg
    // ---------------------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onProtectedBlockBreak(BlockBreakEvent event) {
        if (isOfficialEggBlock(event.getBlock())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "공식 드래곤 알은 파괴할 수 없습니다.");
        } else if (isProtectedBeacon(event.getBlock())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "사망 위치의 보호 비콘은 파괴할 수 없습니다.");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onProtectedBlockBurn(BlockBurnEvent event) {
        if (isProtectedBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onProtectedBlockIgnite(BlockIgniteEvent event) {
        if (isProtectedBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onProtectedBlockEntityChange(EntityChangeBlockEvent event) {
        if (isProtectedBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        for (Block block : event.getBlocks()) {
            if (isProtectedBlock(block) || isProtectedBlock(block.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        for (Block block : event.getBlocks()) {
            if (isProtectedBlock(block) || isProtectedBlock(block.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplosion(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isProtectedBlock);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isProtectedBlock);
    }

    // ---------------------------------------------------------------------
    // Dimension restriction
    // ---------------------------------------------------------------------

    private boolean hasOfficialEggInInventory(Player player) {
        return playerHasOfficialEgg(player);
    }

    private void denyDimensionTravel(Player player, PlayerTeleportEvent event) {
        if (!hasOfficialEggInInventory(player)) {
            return;
        }
        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        Location destination = event.getTo();
        boolean changesDimension = destination != null
                && event.getFrom().getWorld() != null
                && destination.getWorld() != null
                && event.getFrom().getWorld().getEnvironment()
                != destination.getWorld().getEnvironment();
        boolean portalTravel = cause == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_GATEWAY;
        if (!changesDimension && !portalTravel) {
            return;
        }
        event.setCancelled(true);
        player.sendMessage(ChatColor.RED + "공식 드래곤 알을 소지한 동안에는 네더와 엔드로 이동할 수 없습니다!");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPortalTravel(PlayerPortalEvent event) {
        denyDimensionTravel(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onOtherDimensionTeleport(PlayerTeleportEvent event) {
        /* Portal events are handled above; this catches End gateway and API teleport causes. */
        if (event instanceof PlayerPortalEvent) {
            return;
        }
        denyDimensionTravel(event.getPlayer(), event);
    }

    // ---------------------------------------------------------------------
    // Footprints: 5 days, purple direction arrows, hidden at night
    // ---------------------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onOwnerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (gameEnded || eggOwner == null || !eggOwner.equals(player.getUniqueId())
                || eggState != EggState.CARRIED || !hasOfficialEggInInventory(player)) {
            return;
        }
        if (player.isInsideVehicle()) {
            return;
        }

        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null || !from.getWorld().equals(to.getWorld())) {
            return;
        }

        /* Record once per block entered; head rotation alone creates no footprint. */
        if (from.getBlockX() == to.getBlockX()
                && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ()) {
            return;
        }

        FootprintKey key = new FootprintKey(
                to.getWorld().getUID(), to.getBlockX(), to.getBlockY(), to.getBlockZ()
        );

        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        if (Math.abs(dx) + Math.abs(dz) < 0.001) {
            yaw = player.getLocation().getYaw();
        }

        Footprint existing = footprints.get(key);
        if (existing != null) {
            existing.expiresAt = activeTicks + FOOTPRINT_LIFETIME_TICKS;
            existing.yaw = yaw;
            return;
        }

        if (footprints.size() >= MAX_FOOTPRINTS) {
            FootprintKey oldest = footprints.keySet().iterator().next();
            removeFootprint(oldest);
        }
        addFootprintToIndexes(key, new Footprint(activeTicks + FOOTPRINT_LIFETIME_TICKS, yaw));
    }

    private void addFootprintToIndexes(FootprintKey key, Footprint footprint) {
        footprints.put(key, footprint);
        footprintsByChunk.computeIfAbsent(key.chunkKey(), ignored -> new HashSet<>()).add(key);
    }

    private void removeFootprint(FootprintKey key) {
        footprints.remove(key);
        ChunkKey chunk = key.chunkKey();
        Set<FootprintKey> keys = footprintsByChunk.get(chunk);
        if (keys != null) {
            keys.remove(key);
            if (keys.isEmpty()) {
                footprintsByChunk.remove(chunk);
            }
        }
    }

    private void removeExpiredFootprints() {
        Iterator<Map.Entry<FootprintKey, Footprint>> iterator = footprints.entrySet().iterator();
        List<FootprintKey> expired = new ArrayList<>();
        while (iterator.hasNext()) {
            Map.Entry<FootprintKey, Footprint> entry = iterator.next();
            if (entry.getValue().expiresAt <= activeTicks) {
                expired.add(entry.getKey());
            }
        }
        for (FootprintKey key : expired) {
            removeFootprint(key);
        }
    }

    private boolean isItNight() {
        World overworld = Bukkit.getWorlds().stream()
                .filter(world -> world.getEnvironment() == World.Environment.NORMAL)
                .findFirst().orElse(null);
        if (overworld == null) {
            return false;
        }
        long time = overworld.getTime();
        return time >= 13_000L && time < 23_000L;
    }

    private void renderFootprints() {
        if (footprints.isEmpty() || Bukkit.getOnlinePlayers().isEmpty() || isItNight()) {
            return;
        }

        Particle.DustOptions purple = new Particle.DustOptions(Color.fromRGB(225, 75, 255), 2.0f);
        double maxDistanceSquared = FOOTPRINT_VIEW_DISTANCE * FOOTPRINT_VIEW_DISTANCE;

        for (Player viewer : Bukkit.getOnlinePlayers()) {
            World world = viewer.getWorld();
            int centerChunkX = viewer.getLocation().getBlockX() >> 4;
            int centerChunkZ = viewer.getLocation().getBlockZ() >> 4;
            Location viewerLocation = viewer.getLocation();

            for (int cx = centerChunkX - FOOTPRINT_CHUNK_RADIUS;
                 cx <= centerChunkX + FOOTPRINT_CHUNK_RADIUS; cx++) {
                for (int cz = centerChunkZ - FOOTPRINT_CHUNK_RADIUS;
                     cz <= centerChunkZ + FOOTPRINT_CHUNK_RADIUS; cz++) {
                    Set<FootprintKey> chunkFootprints = footprintsByChunk.get(
                            new ChunkKey(world.getUID(), cx, cz)
                    );
                    if (chunkFootprints == null || !world.isChunkLoaded(cx, cz)) {
                        continue;
                    }

                    for (FootprintKey key : chunkFootprints) {
                        Footprint footprint = footprints.get(key);
                        if (footprint == null || footprint.expiresAt <= activeTicks) {
                            continue;
                        }
                        if (!world.getBlockAt(key.x(), key.y(), key.z()).getType().isAir()) {
                            continue;
                        }

                        Location center = new Location(world,
                                key.x() + 0.5, key.y() + 0.12, key.z() + 0.5);
                        if (viewerLocation.distanceSquared(center) > maxDistanceSquared) {
                            continue;
                        }
                        drawArrowForPlayer(viewer, center, footprint.yaw, purple);
                    }
                }
            }
        }
    }

    private void drawArrowForPlayer(Player viewer, Location center, float yaw, Particle.DustOptions purple) {
        double angle = Math.toRadians(yaw);
        double forwardX = -Math.sin(angle);
        double forwardZ = Math.cos(angle);
        double sideX = -forwardZ;
        double sideZ = forwardX;

        /* Arrow shaft. */
        for (double distance = -0.18; distance <= 0.19; distance += 0.09) {
            spawnPurpleDust(viewer,
                    center.getX() + forwardX * distance,
                    center.getY(),
                    center.getZ() + forwardZ * distance,
                    purple);
        }

        /* Two arrow-head wings. */
        double tipX = center.getX() + forwardX * 0.30;
        double tipZ = center.getZ() + forwardZ * 0.30;
        for (int step = 0; step <= 3; step++) {
            double fraction = step / 3.0;
            double back = 0.15 * fraction;
            double side = 0.14 * fraction;
            spawnPurpleDust(viewer,
                    tipX - forwardX * back + sideX * side,
                    center.getY(),
                    tipZ - forwardZ * back + sideZ * side,
                    purple);
            spawnPurpleDust(viewer,
                    tipX - forwardX * back - sideX * side,
                    center.getY(),
                    tipZ - forwardZ * back - sideZ * side,
                    purple);
        }
    }

    private void spawnPurpleDust(Player viewer, double x, double y, double z,
                                 Particle.DustOptions purple) {
        viewer.spawnParticle(Particle.DUST, x, y, z, 1, purple);
    }

    // ---------------------------------------------------------------------
    // Grindstone recipes:
    // 1 stick -> converted Netherrack
    // 1 plank -> converted Diamond Block
    // converted Netherrack + converted Diamond Block -> Dragon Upgrade Template
    // ---------------------------------------------------------------------

    private boolean isEmptyItem(ItemStack item) {
        return item == null || item.getType().isAir() || item.getAmount() <= 0;
    }

    private boolean isPlanks(ItemStack item) {
        return item != null && !item.getType().isAir()
                && item.getType().name().endsWith("_PLANKS");
    }

    private String getConvertedMaterialId(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return null;
        }
        return item.getItemMeta().getPersistentDataContainer()
                .get(convertedMaterialKey, PersistentDataType.STRING);
    }

    private String getGrindstoneRecipeId(GrindstoneInventory inventory) {
        ItemStack upper = inventory.getUpperItem();
        ItemStack lower = inventory.getLowerItem();
        boolean upperEmpty = isEmptyItem(upper);
        boolean lowerEmpty = isEmptyItem(lower);

        if (upperEmpty && lowerEmpty) return null;

        if (upperEmpty || lowerEmpty) {
            ItemStack input = upperEmpty ? lower : upper;
            if (input.getType() == Material.STICK) return "STICK_TO_NETHERRACK";
            if (isPlanks(input)) return "PLANK_TO_DIAMOND_BLOCK";
            return null;
        }

        String upperId = getConvertedMaterialId(upper);
        String lowerId = getConvertedMaterialId(lower);
        boolean hasNetherrack = "NETHERRACK".equals(upperId) || "NETHERRACK".equals(lowerId);
        boolean hasDiamondBlock = "DIAMOND_BLOCK".equals(upperId) || "DIAMOND_BLOCK".equals(lowerId);
        if (hasNetherrack && hasDiamondBlock) return "MATERIALS_TO_TEMPLATE";
        return null;
    }

    private ItemStack createConvertedMaterial(Material material, String id, String displayName) {
        ItemStack item = new ItemStack(material, 1);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ChatColor.LIGHT_PURPLE + displayName);
        meta.setLore(List.of(ChatColor.GRAY + "네더라이트 강화 형판 제작용 변환 재료"));
        meta.getPersistentDataContainer().set(convertedMaterialKey, PersistentDataType.STRING, id);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createGrindstoneRecipeResult(String recipeId) {
        ItemStack result;
        switch (recipeId) {
            case "STICK_TO_NETHERRACK" -> result = createConvertedMaterial(
                    Material.NETHERRACK, "NETHERRACK", "변환된 네더랙");
            case "PLANK_TO_DIAMOND_BLOCK" -> result = createConvertedMaterial(
                    Material.DIAMOND_BLOCK, "DIAMOND_BLOCK", "변환된 다이아몬드 블록");
            case "MATERIALS_TO_TEMPLATE" -> result = createUpgradeTemplate();
            default -> { return null; }
        }
        ItemMeta meta = result.getItemMeta();
        meta.getPersistentDataContainer().set(grindstoneResultKey, PersistentDataType.STRING, recipeId);
        result.setItemMeta(meta);
        return result;
    }

    private void consumeOneFromSlot(GrindstoneInventory inventory, boolean upper) {
        ItemStack item = upper ? inventory.getUpperItem() : inventory.getLowerItem();
        if (isEmptyItem(item)) return;
        ItemStack remaining = item.clone();
        remaining.setAmount(remaining.getAmount() - 1);
        if (upper) inventory.setUpperItem(remaining.getAmount() <= 0 ? null : remaining);
        else inventory.setLowerItem(remaining.getAmount() <= 0 ? null : remaining);
    }

    private void consumeGrindstoneIngredients(GrindstoneInventory inventory, String recipeId) {
        switch (recipeId) {
            case "STICK_TO_NETHERRACK", "PLANK_TO_DIAMOND_BLOCK" -> {
                if (!isEmptyItem(inventory.getUpperItem())) consumeOneFromSlot(inventory, true);
                else consumeOneFromSlot(inventory, false);
            }
            case "MATERIALS_TO_TEMPLATE" -> {
                consumeOneFromSlot(inventory, true);
                consumeOneFromSlot(inventory, false);
            }
            default -> { }
        }
    }

    @EventHandler
    public void onPrepareGrindstone(PrepareGrindstoneEvent event) {
        String recipeId = getGrindstoneRecipeId(event.getInventory());
        event.setResult(recipeId == null ? null : createGrindstoneRecipeResult(recipeId));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTakeGrindstoneRecipeResult(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getType() != InventoryType.GRINDSTONE
                || event.getRawSlot() != 2) {
            return;
        }
        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        String displayedRecipe = clicked.getItemMeta().getPersistentDataContainer()
                .get(grindstoneResultKey, PersistentDataType.STRING);
        if (displayedRecipe == null) return;

        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;

        GrindstoneInventory inventory = (GrindstoneInventory) event.getView().getTopInventory();
        String actualRecipe = getGrindstoneRecipeId(inventory);
        if (!displayedRecipe.equals(actualRecipe)) {
            inventory.setResult(null);
            return;
        }

        ItemStack output = createGrindstoneRecipeResult(actualRecipe);
        // The grindstone uses a temporary PDC marker to identify its preview.
        // Remove that marker before giving the item so the template is vanilla-clean.
        if (output != null && output.hasItemMeta()) {
            ItemMeta outputMeta = output.getItemMeta();
            outputMeta.getPersistentDataContainer().remove(grindstoneResultKey);
            output.setItemMeta(outputMeta);
        }
        consumeGrindstoneIngredients(inventory, actualRecipe);
        inventory.setResult(null);

        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(output);
        for (ItemStack leftover : leftovers.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), leftover);
        }
        player.updateInventory();

        switch (actualRecipe) {
            case "STICK_TO_NETHERRACK" -> player.sendMessage(ChatColor.LIGHT_PURPLE + "막대기 1개가 강화 재료용 네더랙으로 변환되었습니다.");
            case "PLANK_TO_DIAMOND_BLOCK" -> player.sendMessage(ChatColor.LIGHT_PURPLE + "판자 1개가 강화 재료용 다이아몬드 블록으로 변환되었습니다.");
            case "MATERIALS_TO_TEMPLATE" -> player.sendMessage(ChatColor.GOLD + "네더라이트 강화 형판을 제작했습니다!");
            default -> { }
        }
    }

    // Prevent the official egg from being stored in chests or other containers.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onOfficialEggInventoryClick(InventoryClickEvent event) {
        if (!isOfficialEgg(event.getCurrentItem()) && !isOfficialEgg(event.getCursor())) return;
        InventoryType topType = event.getView().getTopInventory().getType();
        int topSize = event.getView().getTopInventory().getSize();
        boolean playerInventoryView = topType == InventoryType.CRAFTING || topType == InventoryType.CREATIVE;
        if (!playerInventoryView || (event.getRawSlot() >= 0 && event.getRawSlot() < topSize)) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player player) {
                player.sendMessage(ChatColor.RED + "공식 드래곤 알은 상자나 다른 보관함에 넣을 수 없습니다.");
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onOfficialEggInventoryDrag(InventoryDragEvent event) {
        if (!isOfficialEgg(event.getOldCursor())) return;
        InventoryType topType = event.getView().getTopInventory().getType();
        int topSize = event.getView().getTopInventory().getSize();
        boolean playerInventoryView = topType == InventoryType.CRAFTING || topType == InventoryType.CREATIVE;
        if (!playerInventoryView || event.getRawSlots().stream().anyMatch(slot -> slot >= 0 && slot < topSize)) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player player) {
                player.sendMessage(ChatColor.RED + "공식 드래곤 알은 상자나 다른 보관함에 넣을 수 없습니다.");
            }
        }
    }

    // ---------------------------------------------------------------------
    // 100-day game and Korean rules / winner display
    // ---------------------------------------------------------------------

    private void startGameFor(Player firstOwner) {
        gameStarted = true;
        gameEnded = false;
        gameTicks = 0L;
        setOwner(firstOwner);
        saveSavedData();

        Bukkit.broadcastMessage(ChatColor.LIGHT_PURPLE + "========================================");
        Bukkit.broadcastMessage(ChatColor.GOLD + "드래곤 에그 서바이벌이 시작되었습니다!");
        Bukkit.broadcastMessage(ChatColor.WHITE + "최초의 드래곤 알 소유자: " + ChatColor.LIGHT_PURPLE + firstOwner.getName());
        Bukkit.broadcastMessage(ChatColor.WHITE + "서버는 마인크래프트 시간 기준 100일 동안 진행됩니다.");
        Bukkit.broadcastMessage(ChatColor.LIGHT_PURPLE + "규칙 확인: /des rules");
        Bukkit.broadcastMessage(ChatColor.LIGHT_PURPLE + "========================================");
        for (Player online : Bukkit.getOnlinePlayers()) {
            sendRules(online);
        }
    }

    private void finishGame() {
        if (gameEnded) {
            return;
        }
        gameEnded = true;
        gameTicks = GAME_LENGTH_TICKS;
        String winnerName = null;
        if (eggOwner != null && eggState != EggState.DROPPED && eggState != EggState.NONE) {
            winnerName = eggOwnerName;
            if (winnerName == null || winnerName.isBlank()) {
                OfflinePlayer winner = Bukkit.getOfflinePlayer(eggOwner);
                winnerName = winner.getName();
            }
            if (winnerName == null || winnerName.isBlank()) winnerName = eggOwner.toString();
        }

        Bukkit.broadcastMessage(ChatColor.GOLD + "========================================");
        Bukkit.broadcastMessage(ChatColor.GOLD + "드래곤 에그 서바이벌 100일이 종료되었습니다!");
        if (winnerName != null) {
            Bukkit.broadcastMessage(ChatColor.YELLOW + "최종 우승자: " + ChatColor.LIGHT_PURPLE + winnerName);
            for (Player player : Bukkit.getOnlinePlayers()) {
                player.sendTitle(ChatColor.GOLD + "100일 생존 성공!",
                        ChatColor.LIGHT_PURPLE + "우승자: " + winnerName, 10, 100, 30);
            }
        } else {
            Bukkit.broadcastMessage(ChatColor.RED + "100일 종료 시점에 드래곤 알 소유자가 없어 우승자가 없습니다.");
            for (Player player : Bukkit.getOnlinePlayers()) {
                player.sendTitle(ChatColor.GOLD + "100일 종료",
                        ChatColor.RED + "최종 우승자 없음", 10, 100, 30);
            }
        }
        Bukkit.broadcastMessage(ChatColor.GOLD + "========================================");
        saveSavedData();
    }

    private void sendRules(Player player) {
        player.sendMessage(ChatColor.LIGHT_PURPLE + "========== 드래곤 에그 서바이벌 규칙 ==========");
        player.sendMessage(ChatColor.WHITE + "1. 최초 공식 드래곤 알이 지급되기 전까지 일반 생존으로 진행합니다.");
        player.sendMessage(ChatColor.WHITE + "2. 공식 드래곤 알을 가진 플레이어가 현재 소유자입니다.");
        player.sendMessage(ChatColor.WHITE + "3. 알을 인벤토리에 소지한 동안 네더와 엔드로 이동할 수 없습니다.");
        player.sendMessage(ChatColor.WHITE + "4. 알 소유자가 알을 가진 채 사망하면 알이 떨어지고 사망 위치에 보호 비콘이 생성됩니다.");
        player.sendMessage(ChatColor.WHITE + "5. 떨어진 알을 다른 플레이어가 획득하면 소유권이 이전됩니다.");
        player.sendMessage(ChatColor.WHITE + "6. 설치된 공식 알은 빈손으로 우클릭하면 다시 회수할 수 있습니다.");
        player.sendMessage(ChatColor.WHITE + "7. 알 소유자가 걸으면 보라색 방향 발자국이 남고 5일 동안 유지됩니다.");
        player.sendMessage(ChatColor.WHITE + "8. 밤에는 지하와 공중을 포함해 모든 발자국이 보이지 않습니다.");
        player.sendMessage(ChatColor.WHITE + "9. 제작대 3×3: 네더랙·다이아몬드·네더랙 / 금 주괴·금 블록·금 주괴 / 블레이즈 막대기·빈칸·블레이즈 막대기.");
        player.sendMessage(ChatColor.WHITE + "10. 대체 제작법: 숫돌에서 막대기→변환 네더랙, 판자→변환 다이아 블록, 두 변환 재료→네더라이트 강화 형판.");
        player.sendMessage(ChatColor.WHITE + "11. F3 디버그 좌표와 플레이어 위치 표시줄은 비활성화되어 있습니다.");
        player.sendMessage(ChatColor.WHITE + "12. 최초 알 지급부터 마인크래프트 시간 100일이 지나면 게임이 종료됩니다.");
        player.sendMessage(ChatColor.YELLOW + "월드 경계: 기본 1000×1000 블록 | 진행 상황: /des status | 제작법: /des template");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "===============================================");
    }

    private String getOwnerName() {
        if (eggOwner == null) {
            return "없음";
        }
        if (eggOwnerName != null && !eggOwnerName.isBlank()) return eggOwnerName;
        OfflinePlayer offline = Bukkit.getOfflinePlayer(eggOwner);
        return offline.getName() == null ? eggOwner.toString() : offline.getName();
    }

    private String getGameTimeText() {
        long completedDays = gameTicks / TICKS_PER_MINECRAFT_DAY;
        long remainingTicks = Math.max(0L, GAME_LENGTH_TICKS - gameTicks);
        long remainingDays = remainingTicks / TICKS_PER_MINECRAFT_DAY;
        long remainingInDay = remainingTicks % TICKS_PER_MINECRAFT_DAY;
        return completedDays + "/" + GAME_LENGTH_DAYS + "일 진행, 남은 시간 약 "
                + remainingDays + "일 " + (remainingInDay / 1000L) + "시간(게임 시간 기준)";
    }

    // ---------------------------------------------------------------------
    // Server-wide rules: hide coordinates and the 26.3 locator bar
    // ---------------------------------------------------------------------

    private void applyServerRules(World world) {
        world.setGameRule(GameRules.REDUCED_DEBUG_INFO, true);
        world.setGameRule(GameRules.LOCATOR_BAR, false);
    }

    private void applyServerRulesToAllWorlds() {
        for (World world : Bukkit.getWorlds()) applyServerRules(world);
    }

    private void applyConfiguredWorldBorder() {
        double size = getConfig().getDouble("world.borderSize", DEFAULT_WORLD_BORDER_SIZE);
        if (size < 16.0 || size > 59_999_968.0) size = DEFAULT_WORLD_BORDER_SIZE;
        for (World world : Bukkit.getWorlds()) {
            WorldBorder border = world.getWorldBorder();
            Location spawn = world.getSpawnLocation();
            border.setCenter(spawn.getX(), spawn.getZ());
            border.setSize(size);
        }
        getConfig().set("world.borderSize", size);
        saveConfig();
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        applyServerRules(event.getWorld());
        double size = getConfig().getDouble("world.borderSize", DEFAULT_WORLD_BORDER_SIZE);
        if (size >= 16.0 && size <= 59_999_968.0) {
            World world = event.getWorld();
            Location spawn = world.getSpawnLocation();
            world.getWorldBorder().setCenter(spawn.getX(), spawn.getZ());
            world.getWorldBorder().setSize(size);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTryEnableCoordinates(PlayerCommandPreprocessEvent event) {
        String commandLine = event.getMessage().toLowerCase(Locale.ROOT).trim();
        if (commandLine.startsWith("/")) commandLine = commandLine.substring(1);
        String[] parts = commandLine.split("\\s+");
        if (parts.length < 2) return;
        String commandName = parts[0];
        if (!(commandName.equals("gamerule") || commandName.endsWith(":gamerule"))) return;
        String rule = parts[1].replace("_", "").replace("-", "");
        if (rule.equals("reduceddebuginfo") || rule.equals("locatorbar")) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "이 서버에서는 좌표와 플레이어 위치 표시 기능을 켤 수 없습니다.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onProtectedCoordinateGameRuleChange(WorldGameRuleChangeEvent event) {
        boolean triesToShowCoordinates = event.getGameRule().equals(GameRules.REDUCED_DEBUG_INFO)
                && event.getValue().equalsIgnoreCase("false");
        boolean triesToEnableLocatorBar = event.getGameRule().equals(GameRules.LOCATOR_BAR)
                && event.getValue().equalsIgnoreCase("true");
        if (!triesToShowCoordinates && !triesToEnableLocatorBar) {
            return;
        }

        event.setCancelled(true);
        if (event.getCommandSender() instanceof Player player) {
            player.sendMessage(ChatColor.RED + "이 서버에서는 좌표와 플레이어 위치 표시 기능을 켤 수 없습니다.");
        }
    }

    // ---------------------------------------------------------------------
    // Commands
    // ---------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("des")) {
            return false;
        }
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        if (args[0].equalsIgnoreCase("rules")) {
            if (sender instanceof Player player) {
                sendRules(player);
            } else {
                sender.sendMessage("규칙은 게임에 접속한 플레이어에게 표시됩니다.");
            }
            return true;
        }

        if (args[0].equalsIgnoreCase("template")) {
            sendTemplateRecipe(sender);
            return true;
        }

        if (args[0].equalsIgnoreCase("status")) {
            sender.sendMessage(ChatColor.LIGHT_PURPLE + "===== 드래곤 에그 서바이벌 상태 =====");
            sender.sendMessage(ChatColor.WHITE + "게임: " + (gameStarted ? (gameEnded ? "종료" : "진행 중") : "시작 전"));
            sender.sendMessage(ChatColor.WHITE + "진행: " + (gameStarted ? getGameTimeText() : "최초 알 지급 대기 중"));
            sender.sendMessage(ChatColor.WHITE + "알 상태: " + eggState.name());
            sender.sendMessage(ChatColor.WHITE + "현재 소유자: " + getOwnerName());
            sender.sendMessage(ChatColor.WHITE + "보호 비콘: " + protectedBeacons.size() + "개");
            sender.sendMessage(ChatColor.WHITE + "남은 발자국: " + footprints.size() + "개");
            return true;
        }

        if (args[0].equalsIgnoreCase("egg")) {
            return handleEggCommand(sender, args);
        }

        if (args[0].equalsIgnoreCase("border")) {
            return handleBorderCommand(sender, args);
        }

        sendHelp(sender);
        return true;
    }

    private boolean handleEggCommand(CommandSender sender, String[] args) {
        if (args.length >= 2 && args[1].equalsIgnoreCase("start")) {
            if (!sender.hasPermission(ADMIN_PERMISSION)) {
                sender.sendMessage(ChatColor.RED + "관리자만 사용할 수 있습니다.");
                return true;
            }
            if (args.length < 3) {
                sender.sendMessage(ChatColor.YELLOW + "사용법: /des egg start <플레이어>");
                return true;
            }
            if (gameStarted || eggState != EggState.NONE) {
                sender.sendMessage(ChatColor.RED + "게임 또는 공식 드래곤 알이 이미 시작되었습니다.");
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[2]);
            if (target == null) {
                sender.sendMessage(ChatColor.RED + "해당 플레이어가 온라인 상태가 아닙니다.");
                return true;
            }
            if (!giveOfficialEgg(target)) {
                sender.sendMessage(ChatColor.RED + "대상 플레이어의 인벤토리에 빈 공간이 없습니다. 빈 공간을 만든 뒤 다시 시도해 주세요.");
                return true;
            }
            startGameFor(target);
            sender.sendMessage(ChatColor.GREEN + target.getName() + "님에게 공식 드래곤 알을 지급하고 100일 게임을 시작했습니다.");
            target.sendMessage(ChatColor.LIGHT_PURPLE + "당신이 최초의 드래곤 알 소유자입니다!");
            return true;
        }

        if (args.length >= 2 && args[1].equalsIgnoreCase("status")) {
            sender.sendMessage(ChatColor.LIGHT_PURPLE + "===== 드래곤 알 상태 =====");
            sender.sendMessage(ChatColor.WHITE + "상태: " + eggState.name());
            sender.sendMessage(ChatColor.WHITE + "소유자: " + getOwnerName());
            sender.sendMessage(ChatColor.WHITE + "보호 비콘 수: " + protectedBeacons.size());
            return true;
        }

        sender.sendMessage(ChatColor.YELLOW + "사용법: /des egg start <플레이어> 또는 /des egg status");
        return true;
    }

    /**
     * Optional helper to set an equal diameter world border on every loaded world.
     * It does not guarantee that a fortress/biome/structure exists inside the border.
     */
    private boolean handleBorderCommand(CommandSender sender, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            sender.sendMessage(ChatColor.RED + "관리자만 사용할 수 있습니다.");
            return true;
        }
        if (args.length < 2) {
            sender.sendMessage(ChatColor.YELLOW + "사용법: /des border <크기>  (예: /des border 1000)");
            return true;
        }
        double size;
        try {
            size = Double.parseDouble(args[1]);
        } catch (NumberFormatException exception) {
            sender.sendMessage(ChatColor.RED + "크기는 숫자로 입력해야 합니다.");
            return true;
        }
        if (size < 16.0 || size > 59_999_968.0) {
            sender.sendMessage(ChatColor.RED + "월드 경계 크기는 16~59,999,968 사이여야 합니다.");
            return true;
        }

        int changed = 0;
        for (World world : Bukkit.getWorlds()) {
            WorldBorder border = world.getWorldBorder();
            Location center = world.getSpawnLocation();
            border.setCenter(center.getX(), center.getZ());
            border.setSize(size);
            changed++;
        }
        getConfig().set("world.borderSize", size);
        saveConfig();
        sender.sendMessage(ChatColor.GREEN + "로드된 " + changed + "개 월드에 월드 경계 크기 "
                + size + "을 적용했습니다.");
        sender.sendMessage(ChatColor.YELLOW + "주의: 이 명령어는 네더 요새나 엔드 지형의 생성 위치를 보장하지 않습니다.");
        return true;
    }

    private void sendTemplateRecipe(CommandSender sender) {
        sender.sendMessage(ChatColor.LIGHT_PURPLE + "===== 네더라이트 강화 형판 제작법 =====");
        sender.sendMessage(ChatColor.YELLOW + "제작대 3×3 배치 (위에서부터):");
        sender.sendMessage(ChatColor.WHITE + "네더랙 | 다이아몬드 | 네더랙");
        sender.sendMessage(ChatColor.WHITE + "금 주괴 | 금 블록   | 금 주괴");
        sender.sendMessage(ChatColor.WHITE + "블레이즈 막대기 | 빈칸 | 블레이즈 막대기");
        sender.sendMessage(ChatColor.GOLD + "위 배치로 바닐라 네더라이트 강화 형판 1개를 제작합니다.");
        sender.sendMessage(ChatColor.GRAY + "대체 숫돌 제작법:");
        sender.sendMessage(ChatColor.WHITE + "막대기 1개 → 변환 네더랙 1개");
        sender.sendMessage(ChatColor.WHITE + "아무 판자 1개 → 변환 다이아몬드 블록 1개");
        sender.sendMessage(ChatColor.WHITE + "변환 네더랙 + 변환 다이아몬드 블록 → 네더라이트 강화 형판 1개");
        sender.sendMessage(ChatColor.GRAY + "숫돌 대체 제작법의 각 재료는 1개씩 소비됩니다.");
        sender.sendMessage(ChatColor.LIGHT_PURPLE + "===================================");
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(ChatColor.LIGHT_PURPLE + "===== Dragon Egg Survival =====");
        sender.sendMessage(ChatColor.WHITE + "/des rules - 한국어 규칙 보기");
        sender.sendMessage(ChatColor.WHITE + "/des status - 게임, 알, 우승 진행 상황 보기");
        sender.sendMessage(ChatColor.WHITE + "/des template - 네더라이트 강화 형판 제작법 보기");
        sender.sendMessage(ChatColor.WHITE + "/des egg status - 공식 알 상태 보기");
        if (sender.hasPermission(ADMIN_PERMISSION)) {
            sender.sendMessage(ChatColor.YELLOW + "/des egg start <플레이어> - 최초 알 지급 및 100일 게임 시작");
            sender.sendMessage(ChatColor.YELLOW + "/des border <크기> - 모든 로드된 월드의 경계 크기 설정");
        }
    }

    // ---------------------------------------------------------------------
    // Join rules
    // ---------------------------------------------------------------------

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        /* Recover ownership if a pickup happened immediately before a restart/disconnect. */
        if (!gameEnded && eggState == EggState.DROPPED && playerHasOfficialEgg(player)) {
            setOwner(player);
            Bukkit.broadcastMessage(ChatColor.LIGHT_PURPLE + "[드래곤 알] "
                    + ChatColor.WHITE + player.getName() + "님이 공식 드래곤 알의 소유권을 획득했습니다!");
        }
        applyServerRules(player.getWorld());
        player.discoverRecipe(upgradeRecipeKey);
        sendRules(player);
        if (gameStarted && !gameEnded) {
            player.sendMessage(ChatColor.YELLOW + "현재 진행 상황: " + getGameTimeText());
        }
    }
}
