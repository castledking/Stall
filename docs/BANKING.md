# Stall-Banking 1.1.0

An optional server addon for pricing ordinary barrel shops in money. A buyer can pick products at several stalls, review the cart, then pay through Allium. The base Stall download includes item trading and `/finditem`.

## Install on your server

Use Java 25. Stop the server and back up the world, player data, Stall, Stall-Banking and Allium together. Replace older versions of each JAR. Use a single server process and the native Allium economy with persistent transfer receipts.

| Tested server | Install together | Settings folder |
| --- | --- | --- |
| Dedicated Fabric 26.4.1 | Stall-Fabric and Stall-Banking-Fabric 1.1.0, Allium-Fabric 1.0.7, Fabric API 0.170.1+26.4.1 | `config/stall-banking/` |
| Sugarcane 26.4.1 (conventional Paper) | Stall-Paper and Stall-Banking-Paper 1.1.0, Allium 1.0.7 with its native economy enabled | `plugins/Stall-Banking/` |

The banking plugin uses Paper APIs and a single main thread. Keep the base plugin alone on Spigot and Folia. If the addon or its economy is missing, existing money shops stay locked. Core shops continue trading items.

Start the server and look for `Stall-Banking is ready, using Allium's economy.` Open the generated [config.yml](../stall-banking/src/main/resources/stall-banking-config.yml) and [lang.yml](../stall-banking/src/main/resources/stall-banking-lang.yml) in the settings folder. Use `/bank reload` with `stall.admin` to apply changes. A fresh install requires authenticated accounts. Leave `money.require-online-mode` enabled on a public server.

When upgrading from dev.1, the first load imports currency, the payment ceiling and the authentication setting from `banking.properties` if a YAML file does not yet exist. The original file becomes `banking.properties.old`. **Link an actual reader to existing money shops.** Prices are stored in cents. Enter prices in ordinary currency units in the new editor and command.

## Set up a shop

1. Make a standard 27-slot barrel shop with `/stall token`. Put the products in the barrel.
2. Sneak and right-click with both hands empty. Select **Trades items** to switch to **Sells for money**. This keeps the old barter costs for switching back.
3. Choose **Edit offers**, set up the items buyers receive and select the sign at the far right of that row. Type `2.50` on the first line and finish. This prices the whole set. A blank line cancels. A price of `0` hides the offer. To set the first offer from chat, look at the shop and run `/bank price 1 2.50`.
4. Place an observer near the shop or right-click one with empty hands. Select individual stalls or **Link all**. Select a linked stall again to disconnect it, or choose **Unlink all** to release the reader. Each stall can belong to one reader at a time. A reader can serve up to five of the same owner's stalls by default.

Right-click a linked reader as the owner to see **Reader sales**. Choose **Manage stalls** to edit links, or look at the reader and use `/bank reader`. Select a linked stall to unlink it or **Unlink all** to release the block. Breaking the reader disconnects its stalls.

## Buy and check out

Use `/finditem buy diamond` to find sellers. `/finditem sell diamond` finds item trades that accept diamonds. Money offers never advertise their saved barter costs. Everyone gets `stall.finditem` by default. Operators get `stall.finditem.teleport` to click coordinates. Base Stall controls the command with `finditem.enabled` and `finditem.max-results` (15 by default).

Right-click the shop. Hover the dye on the right for the full set price and click it to add a set. On Fabric's projected menu, aim at the row and right-click once. Each additional click adds another set. The chat message is configurable under `cart.added`.

* Open `/cart` or its alias `/checkout`. Buyers with items in their cart can also right-click a linked reader. Click a line to remove one set. Shift-click in the inventory menu to remove that line. **Empty the cart** and `/cart clear` remove everything.
* Click **Pay**, run `/cart pay`, or sneak and right-click the reader for immediate checkout. Stay near the linked readers for the items you want to buy. Cart contents do not reserve stock. Unpaid carts are temporary.
* A buyer gets a free card on first payment. Keep a free slot and carry the card in the inventory. `/bank card` issues a replacement and invalidates the old one. `/bank revoke` revokes it. Cards are bound to their account.
* A changed price needs a second confirmation. An edited or removed product leaves the cart. Checkout settles each eligible shop separately. A later stall can fail after an earlier one has been paid. Unavailable lines stay in the cart when possible. Check `/bank history` and use `/bank reclaim` to retry a paid delivery after making room.

`stall.banking.manage`, `stall.banking.buy` and `stall.banking.card` default to everyone. Owners manage their own stalls and buyers also need `stall.use`. Owners cannot pay their own shop.

## Transaction history

Use `/bank history` to open a private display of your purchases and sales across all stalls. Each row shows the item and quantity, the shop name with coordinates underneath, the price and the age of the payment. Red amounts are purchases and green amounts are sales. Aim at **Next** or **Previous** and right-click or press the swap-hands key. Sneak to close.

With an empty cart, a buyer can right-click any linked reader to open this same history. With items in the cart, right-click opens checkout. An owner sees only sales from the stalls currently linked to that reader. Use `/cart` to shop at someone else's stall while managing a reader.

`/bank` is the main command. `/stallbank` still works as an alias.

## Reader upgrades

| Upgrade | Place this block | Radius | Stalls |
| --- | --- | ---: | ---: |
| Base | No upgrade | 16 | 5 |
| Iron | Heavy weighted pressure plate | 32 | 10 |
| Gold | Light weighted pressure plate | 64 | 20 |

An administrator with `stall.admin` can run `/bank give gold` and hand the plate to the shop owner. The owner places it on top of the reader. If that spot is unavailable, place it directly underneath or against a side. For a lectern reader, try setting `card-reader.upgrades.gold.block` to `gold_block` and building the lectern on top of the granted block. A reader uses one upgrade, checking above first, then below, then the sides. Losing the upgrade pauses links outside the remaining limits.

Each named entry under `card-reader.upgrades` defines a block, a radius from 1 to 64 and a maximum of 1 to 45 stalls. Use `/bank reload` after changes. Set `special-items` to `false` to accept ordinary blocks. By default the reader owner must place a marked item. Set `enabled` to `false` in that section to turn upgrades off.

The admin command `/bank give <card|upgrade> [amount]` gives the sender 1–64 items. Tab completion lists the configured upgrades. Cards are bound to the recipient's account. Use `/stall give <player> token [amount]` for shop tokens.

## Reader and card settings

```yaml
card-reader:
  required: true
  block: "observer"
  radius: 16
  max-stalls: 5
  quick-pay: true
  label: true
  upgrades:
    enabled: true
    special-items: true
    iron:
      block: "heavy_weighted_pressure_plate"
      radius: 32
      max-stalls: 10
    gold:
      block: "light_weighted_pressure_plate"
      radius: 64
      max-stalls: 20
card:
  required: true
  item: "paper"
```

The radius is a three-dimensional distance of 1–64 blocks in the same world. Checkout allows another four blocks of reach. The reader limit accepts 1–45 stalls. With `card-reader.required: false` buyers can pay near the stall itself. Disabling `quick-pay` opens the cart on a sneak-click. The floating label shows each buyer their own total. Card and reader requirements are independent.

Fabric accepts registered block and item IDs. On Paper, install the corresponding provider and its resource pack, then use its configured IDs. For example, use `craftengine:default:topaz_ore` and `craftengine:default:topaz`, or `nexo:card_reader` and `nexo:bank_card` if those definitions exist. The reader must be a custom block and the card must be an item. Unknown definitions prevent activation or reject a reload. Reissue cards after changing the base item. CraftEngine was tested with a running provider. The Nexo integration was checked against the 1.1.0 API only.

## Transaction and recovery contract

The server verifies each shop, price, product, account, permission, reader, stock and inventory space before starting that shop's transfer. The journal stores the exact source slots and amounts. Allium records the balance changes with a durable operation receipt. On restart Stall checks that receipt before retrying any stock or delivery work.

| Phase in `<world>/stall-banking/<uuid>.order` | Meaning and recovery |
| --- | --- |
| PREPARED | The immutable receipt ID, buyer, seller, shop, lines, prices and exact source slot changes reached disk. Only the first execution may initiate the payment. Reopening an interrupted record asks Allium for this receipt. |
| CANCELLED | Allium definitively declined or a read-only reconciliation proved no transfer exists. No goods move. |
| PAID | Allium confirmed both balance changes. Match the recorded stock or its barrel receipt before proceeding. A mismatch locks the shop for investigation. |
| RESERVED | The recorded stock was deducted. Goods remain a durable claim until the matching buyer has room. Delivery can resume after login. |
| COMPLETE | The whole delivery and its player receipt were applied. A later restart checks saved cursors in transaction order, including completed entries, in case a vanilla save lagged behind the journal. |

Keep `<world>/stall-banking/` intact, including `accounts.json`, `readers.json` and every order file. A barrel and a buyer each save a receipt alongside the associated inventory using Fabric attachments or Bukkit persistent data. These receipts let recovery skip movements already applied. Preserve completed orders and the Allium ledger. There is no automatic pruning.

**Recovery limits.** A server crash can interrupt separate world, player and economy saves. A partial rollback, independent inventory reset, concurrent server process or external inventory writer can break reconciliation. This preview uses synchronous storage and needs production-scale load, backup and power-loss testing before deployment to a public economy.

If an order stalls, stop new sales and preserve a consistent backup. Check the order ID and terms against Allium's transfer record. Restore access to Allium, load the shop and make room for delivery. If the stored slots disagree with the journal and no matching stock receipt exists, keep the shop locked and reconcile the backup and inventory history. Avoid deleting receipts, manually changing phases or repeating a charge. Ambiguous transfers require operator review.

## Extension points

The shared `MarketExtension` supplies owner controls, prices, reader interactions and checkout panels. Register the extension with `StallFabric.market()` or `StallPlugin.market()`. The shared banking module supplies the cart, link registry and journal. Each platform implements `Host`, `Slots` and `EconomyProvider`. A provider must support definitive read-only lookup after an interrupted transfer.
