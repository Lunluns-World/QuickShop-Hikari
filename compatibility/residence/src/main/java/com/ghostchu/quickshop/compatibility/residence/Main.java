package com.ghostchu.quickshop.compatibility.residence;

import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.api.ResidenceApi;
import com.bekvon.bukkit.residence.containers.Flags;
import com.bekvon.bukkit.residence.containers.ResAdmin;
import com.bekvon.bukkit.residence.containers.ResidencePlayer;
import com.bekvon.bukkit.residence.event.ResidenceDeleteEvent;
import com.bekvon.bukkit.residence.event.ResidenceRentEvent;
import com.bekvon.bukkit.residence.permissions.PermissionGroup;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import com.bekvon.bukkit.residence.protection.FlagPermissions;
import com.ghostchu.quickshop.QuickShop;
import com.ghostchu.quickshop.api.event.economy.ShopPurchaseEvent;
import com.ghostchu.quickshop.api.event.management.ShopCreateEvent;
import com.ghostchu.quickshop.api.event.management.ShopDeleteEvent;
import com.ghostchu.quickshop.api.event.management.ShopPermissionCheckEvent;
import com.ghostchu.quickshop.api.event.settings.ShopSettingEvent;
import com.ghostchu.quickshop.api.event.settings.type.ShopCurrencyEvent;
import com.ghostchu.quickshop.api.event.settings.type.ShopDisplayEvent;
import com.ghostchu.quickshop.api.event.settings.type.ShopItemEvent;
import com.ghostchu.quickshop.api.event.settings.type.ShopNameEvent;
import com.ghostchu.quickshop.api.event.settings.type.ShopOwnerEvent;
import com.ghostchu.quickshop.api.event.settings.type.ShopPlayerGroupEvent;
import com.ghostchu.quickshop.api.event.settings.type.ShopPriceEvent;
import com.ghostchu.quickshop.api.event.settings.type.ShopTypeEnhancedEvent;
import com.ghostchu.quickshop.api.shop.Shop;
import com.ghostchu.quickshop.api.shop.permission.BuiltInShopPermission;
import com.ghostchu.quickshop.common.util.CommonUtil;
import com.ghostchu.quickshop.compatibility.CompatibilityModule;
import com.ghostchu.quickshop.obj.QUserImpl;
import com.ghostchu.quickshop.util.Util;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class Main extends CompatibilityModule {

  private static final String CREATE_FLAG = "quickshop-create";
  private static final String TRADE_FLAG = "quickshop-trade";
  private static final String REMOVE_FLAG = "quickshop-remove";
  private static final Set<String> AUCTION_LOCKED_NODES = Set.of(
          BuiltInShopPermission.DELETE.getRawNode(),
          BuiltInShopPermission.ACCESS_INVENTORY.getRawNode(),
          BuiltInShopPermission.SET_PRICE.getRawNode(),
          BuiltInShopPermission.SET_ITEM.getRawNode(),
          BuiltInShopPermission.SET_SHOPTYPE.getRawNode(),
          BuiltInShopPermission.SET_SHOP_STATE.getRawNode(),
          BuiltInShopPermission.SET_STACK_AMOUNT.getRawNode(),
          BuiltInShopPermission.SET_CURRENCY.getRawNode(),
          BuiltInShopPermission.SET_NAME.getRawNode(),
          BuiltInShopPermission.SET_BENEFIT.getRawNode(),
          BuiltInShopPermission.SET_SIGN_TYPE.getRawNode(),
          BuiltInShopPermission.OWNERSHIP_TRANSFER.getRawNode(),
          BuiltInShopPermission.MANAGEMENT_PERMISSION.getRawNode(),
          BuiltInShopPermission.TOGGLE_DISPLAY.getRawNode());
  private static final Set<Class<?>> AUCTION_LOCKED_SETTINGS = Set.of(
          ShopPriceEvent.class, ShopItemEvent.class, ShopTypeEnhancedEvent.class, ShopOwnerEvent.class,
          ShopNameEvent.class, ShopCurrencyEvent.class, ShopPlayerGroupEvent.class, ShopDisplayEvent.class);
  private boolean whitelist;
  private boolean defaultTrade;
  private boolean allowPermissionOverride;
  private boolean removeFlagEnabled;
  private String msgAuctionLockedCreate;
  private String msgAuctionLockedTrade;
  private String msgAuctionLockedModify;
  private String msgAuctionLockedDelete;
  private volatile MethodHandle auctionCheck;
  private volatile boolean auctionCheckResolved;
  private boolean deleteShopsOnRentEnd;
  private boolean deleteShopsOnResidenceDelete;
  /**
   * Locations of shops already queued for deletion, so overlapping Residence events
   * (a parent residence and its subzones) never delete or refund the same shop twice.
   */
  private final Set<Location> pendingDeletions = ConcurrentHashMap.newKeySet();

  @Override
  public void init() {

    final Plugin resPlug = getServer().getPluginManager().getPlugin("Residence");
    if(resPlug == null) {
      getLogger().info("Dependency not found: Residence");
      Bukkit.getPluginManager().disablePlugin(this);
      return;
    }

    initFlags();
  }

  public void initFlags() {

    whitelist = getConfig().getBoolean("whitelist-mode");
    defaultTrade = getConfig().getBoolean("trade-default", false);
    allowPermissionOverride = getConfig().getBoolean("allow-permission-override");
    removeFlagEnabled = getConfig().getBoolean("enable-remove-flag", true);
    msgAuctionLockedCreate = colorize(getConfig().getString("messages.auction-locked-create", "&c此領地目前正在拍賣中，已凍結禁止建立商店。"));
    msgAuctionLockedTrade = colorize(getConfig().getString("messages.auction-locked-trade", "&c此領地目前正在拍賣中，已鎖定禁止商店交易。"));
    msgAuctionLockedModify = colorize(getConfig().getString("messages.auction-locked-modify", "&c此領地目前正在拍賣中，已鎖定禁止修改商店。"));
    msgAuctionLockedDelete = colorize(getConfig().getString("messages.auction-locked-delete", "&c此領地目前正在拍賣中，已鎖定禁止刪除商店。"));
    deleteShopsOnRentEnd = getConfig().getBoolean("delete-shops-on-rent-end", true);
    deleteShopsOnResidenceDelete = getConfig().getBoolean("delete-shops-on-residence-delete", false);

    FlagPermissions.addFlag(CREATE_FLAG);
    FlagPermissions.addFlag(TRADE_FLAG);
    if(removeFlagEnabled) {
      FlagPermissions.addFlag(REMOVE_FLAG);
    }
  }

  private static String colorize(final String raw) {

    return raw == null ? "" : org.bukkit.ChatColor.translateAlternateColorCodes('&', raw);
  }

  /**
   * Whether the residence is in an ACTIVE auction.
   * <p>
   * Fork only: {@code Residence#isResidenceInAuction(ClaimedResidence)} exists only in the
   * Lunluns-World Residence fork, official Residence has no auction system. The method is looked
   * up with {@link MethodHandles.Lookup#findVirtual}, which (unlike {@link Class#getMethod}) does
   * not resolve the types of Residence's other public methods, so a missing optional plugin such
   * as WorldEdit cannot cause a {@link NoClassDefFoundError}. On official Residence this always
   * returns {@code false}.
   */
  private boolean isResidenceInAuction(final ClaimedResidence residence) {

    if(residence == null) {
      return false;
    }
    final Residence instance = Residence.getInstance();
    if(instance == null) {
      return false;
    }
    if(!auctionCheckResolved) {
      MethodHandle handle = null;
      try {
        handle = MethodHandles.publicLookup().findVirtual(instance.getClass(), "isResidenceInAuction",
                                                          MethodType.methodType(boolean.class, ClaimedResidence.class));
      } catch(final NoSuchMethodException | IllegalAccessException | LinkageError ignored) {
        // Official Residence: no auction system.
      }
      auctionCheck = handle;
      auctionCheckResolved = true;
    }
    final MethodHandle handle = auctionCheck;
    if(handle == null) {
      return false;
    }
    try {
      return (boolean)handle.invoke(instance, residence);
    } catch(final Throwable t) {
      getLogger().warning("Failed to check the Residence auction state of '" + residence.getName() + "': " + t);
      return false;
    }
  }

  private boolean isInAuction(final Location location) {

    if(location == null) {
      return false;
    }
    return isResidenceInAuction(Residence.getInstance().getResidenceManager().getByLoc(location));
  }

  @EventHandler(ignoreCancelled = true)
  public void onEnable(final PluginEnableEvent event) {

    if (!event.getPlugin().getName().equalsIgnoreCase("Residence")) {
      return;
    }

    initFlags();
  }

  @EventHandler(ignoreCancelled = true)
  public void onPreCreation(final ShopCreateEvent event) {

    if(!event.phase().cancellable()) {
      return;
    }

    final Location shopLoc = event.location();
    final ClaimedResidence residence = Residence.getInstance().getResidenceManager().getByLoc(shopLoc);
    if(residence == null) {
      if(whitelist) {
        event.setCancelled(true, getApi().getTextManager().of(event.user(), "addon.residence.you-cannot-create-shop-in-wildness").forLocale());
      }
      return;
    }
    if(isResidenceInAuction(residence)) {
      event.setCancelled(true, msgAuctionLockedCreate);
      return;
    }
    event.user().getBukkitPlayer().ifPresent(player->{
      if(!hasFlag(residence, shopLoc, player, CREATE_FLAG, false)) {
        event.setCancelled(true, getApi().getTextManager().of(event.user(), "addon.residence.creation-flag-denied").forLocale());
      }
    });
  }

  private boolean hasFlag(final ClaimedResidence residence, final Location shopLoc, final Player player, final String name, final boolean baseDefault) {
    if (ResAdmin.isResAdmin(player)) {
      return true;
    }
    final String worldName = shopLoc.getWorld() != null ? shopLoc.getWorld().getName() : residence.getWorldName();
    FlagPermissions worldPerms = null;
    if (worldName != null) {
      final ResidencePlayer rPlayer = ResidencePlayer.get(player);
      final PermissionGroup group = rPlayer != null ? rPlayer.getGroup(worldName) : null;
      final String groupName = group != null ? group.getGroupName() : null;
      worldPerms = groupName != null
          ? Residence.getInstance().getWorldFlags().getPerms(worldName, groupName)
          : Residence.getInstance().getWorldFlags().getPerms(worldName);
    }
    final boolean worldDefault = worldPerms != null
        ? playerHas(worldPerms, player, worldName, name, baseDefault)
        : baseDefault;
    return playerHas(residence.getPermissions(), player, worldName, name, worldDefault);
  }

  private boolean playerHas(final FlagPermissions permissions, final Player player, final String worldName, final String name, final boolean def) {

    final Flags internalFlag = Flags.getFlag(name);
    if(internalFlag != null) {
      return permissions.playerHas(player, worldName, internalFlag, def);
    }
    return permissions.playerHas(player.getUniqueId(), worldName, name, def);
  }

  @EventHandler(ignoreCancelled = true)
  public void onPurchase(final ShopPurchaseEvent event) {

    final Location shopLoc = event.getShop().bukkitLocation();
    final ClaimedResidence residence = Residence.getInstance().getResidenceManager().getByLoc(shopLoc);
    if(residence == null) {
      return;
    }
    if(isResidenceInAuction(residence)) {
      event.setCancelled(true, msgAuctionLockedTrade);
      return;
    }
    event.getPurchaser().getBukkitPlayer().ifPresent(player->{
      if(!hasFlag(residence, shopLoc, player, TRADE_FLAG, defaultTrade)) {
        event.setCancelled(true, getApi().getTextManager().of(player, "addon.residence.trade-flag-denied").forLocale());
      }
    });
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void permissionOverride(final ShopPermissionCheckEvent event) {

    if(event.shop().isEmpty()) {
      return;
    }
    final Shop shop = event.shop().get();
    final Location shopLoc = shop.bukkitLocation();
    final ClaimedResidence residence = ResidenceApi.getResidenceManager().getByLoc(shopLoc);
    if(residence == null) {
      return;
    }
    final boolean quickShopNode = event.pluginNamespace().equals(QuickShop.getInstance().getJavaPlugin().getName());
    // Auction freeze for staff and other non-owners. The shop owner never reaches this event
    // (ContainerShop#playerAuthorize returns early), see the setting and delete handlers below.
    if(isResidenceInAuction(residence)) {
      if(quickShopNode && AUCTION_LOCKED_NODES.contains(event.permissionNode())) {
        event.hasPermission(false);
      }
      return;
    }
    if(allowPermissionOverride && Objects.equals(residence.getOwnerUUID(), event.playerUUID())) {
      event.hasPermission(true);
      return;
    }
    // The quickshop-remove flag only grants deleting shops, not editing them or accessing their inventory.
    // It never covers the residence owner's own shops, so a tenant cannot remove the landlord's shops.
    if(removeFlagEnabled && quickShopNode
       && BuiltInShopPermission.DELETE.getRawNode().equals(event.permissionNode())) {
      final UUID shopOwner = shop.getOwner().getUniqueIdIfRealPlayer().orElse(null);
      if(shopOwner != null && shopOwner.equals(residence.getOwnerUUID())) {
        return;
      }
      final Player player = Bukkit.getPlayer(event.playerUUID());
      if(player != null && hasFlag(residence, shopLoc, player, REMOVE_FLAG, false)) {
        event.hasPermission(true);
      }
    }
  }

  /**
   * Auction freeze for the shop owner: QuickShop fires these setting events in the cancellable
   * MAIN phase for price, item, type, owner, name, currency, staff and display changes.
   */
  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void onShopSetting(final ShopSettingEvent<?> event) {

    if(!event.phase().cancellable() || !AUCTION_LOCKED_SETTINGS.contains(event.getClass())) {
      return;
    }
    if(isInAuction(event.shop().bukkitLocation())) {
      event.setCancelled(true, msgAuctionLockedModify);
    }
  }

  /**
   * Auction freeze for shop deletion by anyone, including the owner. Needs the Lunluns-World
   * QuickShop-Hikari fork, where SimpleShopManager#deleteShop fires ShopDeleteEvent in the
   * cancellable PRE_CANCELLABLE phase; upstream fires it in PRE, which cannot be cancelled.
   */
  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void onShopDelete(final ShopDeleteEvent event) {

    if(!event.phase().cancellable() || event.shop().isEmpty()) {
      return;
    }
    if(isInAuction(event.shop().get().bukkitLocation())) {
      event.setCancelled(true, msgAuctionLockedDelete);
    }
  }

  /**
   * QuickShop deletes a shop from a MONITOR BlockBreakEvent handler, so a cancelled deletion would
   * leave a shop without its block. Stop breaking shop blocks and their signs during an auction instead.
   */
  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onShopBlockBreak(final BlockBreakEvent event) {

    final Location loc = event.getBlock().getLocation();
    if(getApi().getShopManager().getShopIncludeAttached(loc) == null || !isInAuction(loc)) {
      return;
    }
    event.setCancelled(true);
    event.getPlayer().sendMessage(msgAuctionLockedDelete);
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onResidenceRentEnd(final ResidenceRentEvent event) {

    if(!deleteShopsOnRentEnd) {
      return;
    }
    final ResidenceRentEvent.RentEventType cause = event.getCause();
    if(cause != ResidenceRentEvent.RentEventType.RENT_EXPIRE && cause != ResidenceRentEvent.RentEventType.UNRENTABLE) {
      return;
    }
    final ClaimedResidence residence = event.getResidence();
    if(residence == null || residence.getName() == null || residence.getWorldName() == null) {
      return;
    }
    final String resName = residence.getName();

    // RENT_EXPIRE fires before Residence tries to auto-renew, and UNRENTABLE fires before the rent
    // is cleared, so check the outcome one tick later.
    QuickShop.folia().getScheduler().runLater(()->{
      final ClaimedResidence live = Residence.getInstance().getResidenceManager().getByName(resName);
      // Abort if the residence was removed or replaced, or if it is rented again (renewed or new tenant).
      if(live != residence || live.isRented()) {
        return;
      }
      final int queued = deleteShopsInResidence(live, live.getOwnerUUID(), true,
                                                "Residence: shop deleted because rent ended in " + resName);
      if(queued > 0) {
        getLogger().info("Queued deletion of " + queued + " shop(s) in residence '" + resName + "' after its rent ended.");
      }
    }, 1L);
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onResidenceDelete(final ResidenceDeleteEvent event) {

    if(!deleteShopsOnResidenceDelete) {
      return;
    }
    // A lease expiry is followed by ResidenceManager#removeResidence, which fires the event again.
    if(event.getCause() == ResidenceDeleteEvent.DeleteCause.LEASE_EXPIRE) {
      return;
    }
    final ClaimedResidence residence = event.getResidence();
    if(residence == null || residence.getName() == null || residence.getWorldName() == null) {
      return;
    }
    final String resName = residence.getName();

    // Only act once the residence is really gone, in case another plugin vetoed the removal.
    QuickShop.folia().getScheduler().runLater(()->{
      if(Residence.getInstance().getResidenceManager().getByName(resName) == residence) {
        return;
      }
      final int queued = deleteShopsInResidence(residence, null, false,
                                                "Residence: shop deleted because residence '" + resName + "' was deleted");
      if(queued > 0) {
        getLogger().info("Queued deletion of " + queued + " shop(s) because residence '" + resName + "' was deleted.");
      }
    }, 1L);
  }

  /**
   * Queues deletion of the shops inside a residence.
   *
   * @param residence           the residence
   * @param preserveOwner       shops owned by this player are kept, may be null
   * @param exactResidenceMatch only delete shops whose deepest residence is this residence, so shops in
   *                            separately managed subzones are kept
   * @param reason              the reason written to the shop removal log
   *
   * @return the number of shops queued for deletion
   */
  private int deleteShopsInResidence(final ClaimedResidence residence, final UUID preserveOwner,
                                     final boolean exactResidenceMatch, final String reason) {

    int count = 0;
    for(final Shop shop : getApi().getShopManager().getShopsInWorld(residence.getWorldName())) {
      final Location loc = shop.bukkitLocation();
      if(loc == null || loc.getWorld() == null || !residence.containsLoc(loc)) {
        continue;
      }
      if(exactResidenceMatch) {
        final ClaimedResidence deepest = Residence.getInstance().getResidenceManager().getByLoc(loc);
        if(deepest != residence) {
          continue;
        }
      }
      if(preserveOwner != null && preserveOwner.equals(shop.getOwner().getUniqueIdIfRealPlayer().orElse(null))) {
        continue;
      }
      if(!pendingDeletions.add(loc)) {
        continue;
      }
      Util.regionThread(loc, ()->{
        try {
          // The shop may have been removed or replaced since it was queued.
          if(getApi().getShopManager().getShop(loc, true) != shop) {
            return;
          }
          recordDeletion(QUserImpl.createFullFilled(CommonUtil.getNilUniqueId(), "Residence", false), shop, reason);
          getApi().getShopManager().deleteShop(shop);
        } finally {
          pendingDeletions.remove(loc);
        }
      });
      count++;
    }
    return count;
  }

}
