# Stall 1.1.0

## Before upgrading

Back up the stopped server's world, player files, Stall configuration and any external player-data store as one recovery point. Test on a private copy. Never install a JAR with `test-only`, `server-tests` or `Probe` in its name on a live server.

The base installation still needs one platform JAR and, on Fabric, Fabric API. Stall-Banking and Allium are optional. The first startup reads existing shops, tokens, overrides, player settings and schema 1 or 2 returns. An untouched shop still uses the earliest compatible schema. Names, appearance, paused sales and shop type select shop schema 4. The token ledger moves to schema 3 on write. Older builds cannot safely process these files. Restore the entire recovery point to downgrade. Keep the live data for investigation first.

## Rewards and refunds

Use `/stall give <player> token [amount]` for a manual grant with `stall.admin`. Use `stall admin give <player-or-uuid> [amount] [event-id]` from a console or promotion integration. Use a UUID for offline grants if the server has never seen that name. The existing per-command cap applies. Each command without an event ID is an independent grant. For automatic promotions supply one stable event ID per occurrence, for example `stall admin give Sam 12 season4.gold.118`. A retry for Sam with the same ID and amount is a no-op. A different amount under that ID is refused. Use 1 to 80 ASCII letters, digits, dots, underscores or hyphens. A recurring reward needs a fresh ID for each occurrence. Deny `stall.token` if self-service tokens should be unavailable.

A successful admin command acknowledges durable credit. Only the inserted portion counts as delivered. The server fills matching stacks and then empty storage slots. Full inventories, disconnected players and offline owners retain the difference. Join reminders, partial rewards and a full reclaim tell the player to free space and use `/stall reclaim`. Existing token items keep their marker. The plugin never calls the overflow drop helper for a grant or refund. A player manually dropping their own token and the normal contents of a broken container are separate mechanics.

The world's `stall/returns.json` records cumulative credits, the pending projection, optional reward IDs and retired shop IDs. An ordered write precedes the inventory task. A monotonic receipt lives with the player's inventory in Fabric persistent attachments or Bukkit player PDC. A reclaim reads the actual receipt again, so saving the player and ledger in either order is safe when both restore to a coherent world. Repeated and simultaneous calls serialize against that receipt. A shop's refund is recorded before its file is removed. Corrupt or newer ledgers stop loading. Preserve the file instead of deleting it.

**Recovery boundary.** The platform must persist inventory and player tags together. Never reset player data or move just the ledger between servers. Rolling a player's receipt back independently can reissue historical grants. Inventory-sync plugins that omit these tags, changes between Fabric and Bukkit, account UUID remapping and cross-server writers require an explicit reconciliation before starting. For a planned platform migration, stop and back up, finish or record outstanding grants, compare each saved credit against the source player's receipt and migrate the receipt with the inventory. Do not copy a Fabric attachment into Bukkit as raw NBT. Numeric receipts are platform-specific. A pending count alone cannot prove the last player save succeeded. Preserve reward IDs and shop tombstones. No historical tokens that already despawned before upgrade can be reconstructed automatically.

## Owner controls

Sneak and right-click with both hands empty. Regular right-click still opens the owner's protected storage. The dashboard offers the following controls.

* **Sales** pauses new purchases, including from already-open buyer screens. A missing container marker is a separate pause mechanism.
* **Edit offers** opens the familiar editor. A shop supports six offers. The inventory buyer layout stays the same.
* **Manage stock** shows the reward items and the number of complete sets available per offer. Select a row's status to edit offers. Restock returns to the normal protected container interaction. The dashboard cannot bypass land claims.
* **Rename** gives the command `/stall rename <name>`. Aim at the shop. Use `-` to restore the default owner title. Names allow up to 32 plain characters. Formatting and control characters are rejected.
* **Preview** opens the buyer view. The dashboard also samples the cycling reward, even when the world case is hidden. The projected glass tile shows the sample. Previewing a live trade uses normal purchase rules.
* **Glass case** toggles visibility. **Cycle speed** selects the server default or two, four or eight seconds. Both controls require `stall.display` and enabled owner customization. The server's glass switch always wins.
* Addons can supply additional controls when their provider and the player's permissions allow them.

## Configuration and gestures

Copy [display.properties](examples/display.properties) beside `config.yml` in `config/stall/` on Fabric or `plugins/Stall/` on Bukkit. Use `/stall admin reload`. The generated default is `INVENTORY`. An unknown renderer name falls back to the inventory. Glass defaults on, view distance accepts 4 to 64 blocks and the default cycle interval accepts 40 to 1,200 ticks. Leave air directly above the container. The case samples the first product of each nonempty offer and changes scale before and after switching items. The server avoids replacing idle displays.

| Runtime | Showcase | Menus |
| --- | --- | --- |
| Fabric dedicated | Per-viewer glass, product, name and optional reader packets. No level entities. | Inventory or private `TEXT_DISPLAY` dashboard, buyer, reader and cart screens. |
| Spigot and conventional Paper | Shared non-persistent glass, item and text while a viewer is near. | Inventory. |
| Regionized Paper, Folia and Canvas | Existing sign fallback. Entity cases are disabled to avoid off-region entity removal during plugin teardown. | Inventory with ownership checks. |

For `TEXT_DISPLAY`, point at a button and use the swap-hands key (normally **F**) or right-click the button. Select a barter offer twice within four seconds to confirm. Select a money offer once to add it to the cart. Move away, sneak again, choose Close, change dimension or wait one minute to dismiss. **Open as chest** opens the inventory view. Reduce `screen-scale` for narrow windows and low FOV (range 0.55–1.2). Aim uses a fixed plane in world coordinates. Changing FOV does not alter the selected point. A proxy translating to a client that cannot render display entities may hide them without telling the server. Use `INVENTORY` for that audience. Stock and detailed offer editing use inventory menus. [Banking](BANKING.md) adds a sign in the last slot of each money offer for setting its price. No client install or pack is required.
