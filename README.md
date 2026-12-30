<p align="center">
<img alt="Stall" width=100% height=auto src="https://repository-images.githubusercontent.com/1432633879/bbf4e67b-8a41-4572-9fb6-e09fcdba33fb">
</p>

<p align="center">
  <a href="https://discord.com/invite/pCKdCX6nYr"><img alt="Discord" src="https://img.shields.io/badge/Discord-Community-5865F2?style=for-the-badge&logo=discord&logoColor=white"></a>
  <a href="https://github.com/castledking/Stall"><img alt="GitHub Repository" src="https://img.shields.io/badge/GitHub-Repository-181717?style=for-the-badge&logo=github"></a>
  <a href="https://github.com/castledking/Stall/issues"><img alt="GitHub Issues" src="https://img.shields.io/badge/GitHub-Issues-181717?style=for-the-badge&logo=github"></a>
  <a href="https://github.com/castledking/Stall/wiki"><img alt="GitHub Wiki" src="https://img.shields.io/badge/GitHub-Wiki-181717?style=for-the-badge&logo=github"></a>
  <a href="https://castled.codes"><img alt="CASTLED CODEX" src="https://castled.codes/assets/logo-banner.png" width="140" height="35"></a>
</p>

**Stall** is a player shop system for Minecraft servers. It runs as a plugin on Spigot, Paper, Purpur and Folia, and as a Fabric mod on dedicated servers. Players turn an ordinary barrel, chest or shulker box into a shop, stock it with items, and set up trades that other players can buy with a click.

Stall shops are real blocks with real stock. There is no client mod and no resource pack, and no stock kept in a plugin file: what a shop sells is whatever sits in its container, and players on an unmodified client can use every part of it.

> **[Stall 1.1.0](https://modrinth.com/plugin/stall)** • Read the [upgrade and reward guide](docs/MANAGEMENT.md) before opening existing worlds. Back up the token ledger and player data together. See [test coverage](docs/TESTING.md) and the optional [Stall-Banking addon](docs/BANKING.md).

---

## How it works

1. **Get a Stall token** with `/stall token`.
2. **Use the token on a barrel, chest or shulker box** you're allowed to open. It becomes your shop, and whatever is inside is your stock.
3. **Set up offers.** Sneak and right-click your shop with both hands empty. Choose **Edit offers**. Each trade can have up to two items the buyer pays, and up to three items they get back, each with its own quantity. Click an item from your inventory into a slot to add it; your item stays with you.
4. **Players buy with a click.** Anyone else who right-clicks your shop sees your offers and can buy any offer the shop has stock for.
5. **Move it whenever you like.** Break your shop or use `/stall remove` and the token comes back to you, ready to set up somewhere else.

Shops can be barrels, chests, trapped chests or shulker boxes. A double chest is one shop with 54 slots of stock, and players with `stall.barrel.large` or `stall.shulker.large` get barrels or shulker boxes that hold 54 too.

## Shop signs

Players with `stall.create` and `stall.create.sign` can create a shop without a token. Write `[Stall]`
on the front of a sign (standing, wall, or hanging), then right-click a supported container touching the
sign within 30 seconds. The container click must be allowed by any claim or protection plugin. Click the
linked sign to open the owner or buyer menu. The container still holds the stock and controls the shop's
lifetime. Shop owners can break their linked sign to unlink it, or write `[Stall]` on a new adjacent sign
and click their shop container to move the sign where they want it.

Nearby players see the owner, unique listed reward items, and the number of matching items in stock.
The item count alternates with a scrolling list. Token shops show the same information on a virtual
wall sign attached to the front/side of the container first (fixed in place), or on top if no horizontal
side is open. Stall sends the display separately to each player; it does not place blocks in the world.

Set `signs.creation: false` to turn off creating shops from signs, `signs.display: false` to hide the
formatted displays, or `signs.token-display: false` to hide just the virtual signs on token shops.
Set `signs.scroll-items: false` to keep the item count steady, or tune `signs.scroll-step-ticks`,
`signs.scroll-pause-ticks`, `signs.scroll-width`, `signs.selling-format`, and `signs.line-1`..`line-4`
in `config.yml`, and `/stall admin reload` applies changes.

## Features

- **Shop search** with `/finditem buy diamond` or `/finditem sell oak log`. Operators can click the coordinates to visit a shop.
- **[Stall-Banking](docs/BANKING.md)** adds per-offer prices, a shared shopping cart, upgradeable readers and a private `/bank history` display on dedicated Fabric and conventional Paper. It requires Allium's native economy.
- **Owner dashboard** for sales status, naming, offers, stock, previews and display settings. Nearby players see a glass case that cycles through up to six products on Fabric and conventional Paper or Spigot. Regionized servers keep signs and inventory menus.
- **Optional display menus** on Fabric. Set `menu=TEXT_DISPLAY` in [display.properties](docs/examples/display.properties) for projected owner, buyer, reader and cart controls. Inventory remains the default.
- **Persistent rewards** for rank promotions, offline grants, full inventories and shop refunds. Free up space and run `/stall reclaim`. Give each promotion its own retry-safe ID, for example `stall admin give Sam 12 season4.gold.118`.

- **Physical shops:** a shop is a vanilla barrel, chest, trapped chest or shulker box, and its contents are the shop's stock. Payments go into the same container.
- **Custom furniture & block models:** supports custom blocks and models from **CraftEngine**, **Nexo**, and **Oraxen** as shop containers, with configurable stock capacity (9 to 54 slots) and custom inventory titles.
- **Configurable tokens:** customize the token item (such as `player_head` or `paper`), set custom model data, or apply Base64/minecraft-heads dev textures.
- **Double chests:** a double chest is one shop covering both halves, 54 slots of stock. Owners can expand their chest shops; other players must place separate chests.
- **Large containers:** give players `stall.barrel.large` or `stall.shulker.large` and their barrel or shulker box shops hold 54 slots of stock instead of 27. The owner opens one 54-slot view: the container's own 27 slots on top, and 27 extra slots below, saved on the block itself so they stay in step with it. Breaking a shulker shop drops all stock safely and returns an empty shulker box along with the Stall token.
- **Two-for-three trades:** every offer has two payment slots and three reward slots. Each slot holds up to one stack of its item, so a buyer pays up to two stacks and gets up to three, 192 of most items. A slot can be left empty. For example, *1 emerald → 16 cobblestone + 4 coal*, or *1 diamond + 2 gold ingots → 8 iron ingots + 4 redstone + 1 lapis*.
- **Several offers per shop:** one row per offer, so a shop with three offers fits in a barrel-sized menu and a shop with up to six still fits on one page.
- **Clear availability:** each offer shows whether it's in stock, whether you can afford it, and whether the shop has room for your payment.
- **All-or-nothing trades:** every trade is checked in full before anything moves. You get everything you paid for, or nothing changes at all. No partial trades and no lost items when an inventory is almost full.
- **Exact item matching:** enchantments, names, durability, potion types and other item data all count, so a renamed or damaged item is never mistaken for the item an offer asks for.
- **Shop limits by permission:** set how many shops each rank can own using permission tiers such as `stall.limit.5`. Works with LuckPerms on both Paper and Fabric.
- **Claim friendly:** you can only turn a container into a shop where you could open it anyway, so GriefPrevention and other protection plugins and mods decide where shops can go. Buyers can still use shops inside claims they aren't trusted in.
- **Protected stock:** other players can't break a shop or open its container, and hoppers can't drain it, though they can still fill it. Explosions leave shop containers and their stock intact while damaging nearby blocks normally. Copper chests can't be shops, because copper golems take items out of them.
- **Quiet when you want it:** each player can turn off the message after every purchase, the messages about sales from their own shops, or both, with `/stall messages`. Their choice is kept across restarts.
- **Token hints:** using a Stall token on air or on a block that can't become a shop tells the player what the token is for. The message is set in `lang.yml` (`shops.token-hint`), can be several lines, and can be turned off.
- **Vanilla clients:** no client mod or resource pack is needed on either platform.
- **One data format:** Spigot, Paper and Fabric servers read and write the same shop data.

## Requirements

Choose the base [Stall download](https://modrinth.com/plugin/stall) for your server. Money shops also require Allium 1.0.7 and the matching Stall-Banking supplementary file on dedicated Fabric or conventional Paper.

| Platform | Minecraft | Java | Also needs |
| --- | --- | --- | --- |
| Spigot / Paper / Purpur / Folia | 26.1–26.4.1 | 25 | A server build for your Minecraft version |
| Fabric (dedicated server) | 26.1.2–26.4.1 | 25 | Fabric Loader 0.19.3+ and matching Fabric API |

For 26.4 and 26.4.1 we tested Paper builds 71 and 72 respectively, and dedicated Fabric with Loader 0.20.1 and matching Fabric API. Use Loader 0.20.1 for these Fabric builds. Folia was previously verified on 26.3. See [server checks](docs/TESTING.md) for coverage.

On Fabric 26.4.x, restart after editing `commands.aliases`. Other settings still apply with `/stall admin reload`.

LuckPerms is optional on both platforms. Without a permission plugin or mod, Stall uses the defaults in the [permissions](#permissions) table: everyone can trade and own 3 shops, and operators can manage every shop.

## Commands

| Command | |
| --- | --- |
| `/stall` | Show how shops work and the commands below. |
| `/stall token [amount]` | Get Stall tokens. |
| `/stall list` | List your shops and your shop limit. |
| `/stall list <player>` | List another player's shops. Needs `stall.admin`. |
| `/stall info` | Show the owner and offers of the shop you're looking at. |
| `/stall remove` | Remove the shop you're looking at and give its token back to its owner. Operators can remove any shop. |
| `/stall rename <name or ->` | Name the targeted shop or reset its title. |
| `/stall reclaim` | Collect pending grants and refunds that fit in your inventory. |
| `/stall preview` | See your own shops the way buyers do, to test them. |
| `/stall messages [purchases\|sales]` | Turn your purchase confirmations, sale messages, or both off or back on. |
| `/stall give <player> token [amount]` | Grant shop tokens with `stall.admin`. |
| `/bank history` | Review your purchases and sales across all stalls with Stall-Banking. |
| `/bank give <card or upgrade> [amount]` | Give yourself cards or reader upgrades with `stall.admin`. |
| `/stall admin give <player-or-uuid> [amount] [event-id]` | Credit tokens, including offline rewards. Reuse an event ID for retries. |
| `/stall admin max <limit\|offers> <set\|add\|take> <player> <amount>` | Set, add, or take from a player's shop limit or max offers override. |
| `/stall admin max <limit\|offers> reset <player>` | Reset a player's shop limit or max offers override. |
| `/stall admin reload` | Reload `config.yml` and `lang.yml`. |

## Permissions

On Fabric, the same permissions are checked through Fabric API's permission API, so LuckPerms nodes are written the same way on both platforms.

| Permission | Default | |
| --- | --- | --- |
| `stall.display` | everyone | Change the glass case and cycle speed when enabled by the server. |
| `stall.use` | everyone | Open shops and buy from them. |
| `stall.create` | everyone | Turn a barrel, chest or shulker box into a shop with a token. |
| `stall.create.sign` | operators | Link a `[Stall]` sign to an adjacent container without spending a token. |
| `stall.token` | everyone | Use `/stall token`. |
| `stall.limit.<n>` | none | Own up to `n` shops, from 0 to 100. The highest tier you have wins. |
| `stall.limit.unlimited` | op | Own any number of shops. |
| `stall.offers.<n>` | none | Have up to `n` offers per shop (1 to 6). Overrides server default. |
| `stall.barrel.large` | none | Barrel shops hold 54 slots of stock instead of 27. Shops made before the permission was given grow the next time their owner opens them; a large barrel stays large. |
| `stall.shulker.large` | none | Shulker box shops hold 54 slots of stock instead of 27. |
| `stall.admin` | op | Edit and remove any shop, list anyone's shops, and use `/stall admin`. |

Players without a `stall.limit` tier can own 3 shops.

For rank rewards, grant `/lp group <rank> permission set stall.barrel.large true`. If tokens should come
only from playtime rewards, deny `stall.token` for ordinary players and have the reward script run
`stall admin give <player> <amount>` from the server console. Otherwise `/stall token` is available to everyone.

## Where shops are saved

Stall keeps its data in the world's own save folder, so backing up the world backs up its shops too:

```
<world>/stall/
  shops/<shop id>.json   one file per shop: its owner, location and offers
  shops/_broken/         files that couldn't be loaded, moved aside instead of deleted
  shops/_orphaned/       removed shop records kept for recovery
  returns.json           credits, pending grants, reward IDs and shop refund records
```

Settings that belong to the server rather than the world sit beside `config.yml` (`plugins/Stall/` on
Spigot, Paper and Folia; `config/stall/` on Fabric): `overrides.json` for `/stall admin max`, and
`player-settings.json` for the messages each player turned off.

Spigot, Paper and Fabric use the same files. Every shop's container also carries the shop's id. If the container at a
shop's spot doesn't, for example because it was replaced, the shop pauses until its owner sneaks and
right-clicks it, rather than selling whatever is in the new container.

A large barrel's 27 extra slots are saved on the barrel itself, as block data written with the chunk, so a
world backup or rollback keeps them in step with the barrel's own contents. Vanilla can't see them, so empty a
large barrel's extra slots before removing Stall or moving the world between Fabric and Spigot/Paper: each of
those keeps block data its own way. Missing containers are checked on chunk load, on interaction, and every ten seconds while loaded. Their shop records are archived and any consumed token is queued for `/stall reclaim`; unloaded chunks are left alone.

## Building

Building needs Java 25.

```bash
./gradlew build
```

| Module | What it is | Output |
| --- | --- | --- |
| `stall-core` | Shop model, trade planner and menu layout, shared by both platforms. It has no Paper, Fabric or Minecraft code, and the build fails if any creeps in. | bundled into both jars |
| `stall-paper` | The plugin for Spigot, Paper, Purpur and Folia. | `stall-paper/build/libs/Stall-Paper-<version>.jar` |
| `stall-fabric` | The Fabric mod. Install it with Fabric API. | `stall-fabric/build/libs/Stall-Fabric-<version>.jar` |
| `stall-banking` | Cart settlement, order journal and provider contract. | bundled in the addon |
| `stall-banking-paper` | Optional Paper addon with Allium transfers and CraftEngine or Nexo reader and card support. | `stall-banking-paper/build/libs/Stall-Banking-Paper-<version>.jar` |
| `stall-banking-fabric` | Optional server addon for the receipt-enabled Allium native economy. | `stall-banking-fabric/build/libs/Stall-Banking-Fabric-<version>.jar` |

[docs/TESTING.md](docs/TESTING.md) is the checklist for testing a build in game.
