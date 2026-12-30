# Testing Stall

## 1.1.0-dev.1 • 30 December 2026

Use Java 25. The offline option requires primed dependency caches. Never put probe builds in a real server's plugins or mods directory. Probes change blocks, balances and inventories.

```sh
./gradlew --offline --max-workers=4 build :stall-fabric:probeJar :stall-paper:serverTestArtifacts
```

The development run passed 132 shared tests, 15 Fabric tests and 7 banking tests, with no skipped cases. The separate Allium build passed the 3 NativeSettlementTest cases. The banking suite exercises a race for the last item, reused card IDs, a lost response from the economy provider, restarts at both inventory writes, stale world saves, stock and price changes and insufficient funds. Token tests cover overlapping grants and claims, partial capacity, both player and ledger save orders and failed receipts.

### Server observations

* Sugarcane Paper aa29342 and Canvas a284114, both 26.4.1, logged `STALL_SERVER_CHECKS_PASS`. The server harness uses the platform inventory and persistent data with a simulated player. A full inventory held 12 rewards pending. A stack of 60 accepted four. The final eight were delivered once after space was freed. Retrying the grant ID did not add credit.
* The base Fabric reward rehearsal used a connected protocol client. A full inventory held 12 pending with no item drop. After collection and logout, an offline grant of four survived restart. Two reclaim attempts ended with 16 tokens, 16 cumulative credits and nothing pending.
* Dedicated Fabric 26.4 with Loader 0.20.1, Fabric API 0.169.3+26.4 and Allium 1.0.7-dev.1 ran the checkout below with two connected protocol clients. The projected owner control accepted a swap-hands action and the projected buyer traded one emerald for two diamonds only on the second click. The probe checked cart controls, stock and account balances on the server. This does not assess visual polish, usability at different FOVs, translation proxies or performance under load.

### Repeat the Fabric integration test

1. Start with an empty disposable server with `level-name=world`. Follow [the addon setup](BANKING.md) and enable `menu=TEXT_DISPLAY`. Add `stall-fabric/build/probe/Stall-Fabric-1.1.0-dev.1-test-only.jar` and start Java with `-Dstall.probe=true`. Only in a network namespace isolated from other machines, use offline login and `require-online-mode=false`. Keep a vanilla superflat overworld and allow the two clients to remain stationary.
2. Connect OwnerProbe and BuyerProbe. Run the following console commands and wait for both clients to acknowledge the positions.

```text
fill -2 79 -2 3 79 4 stone
tp OwnerProbe 0.5 80 0.5 0 30
tp BuyerProbe 1.5 80 0.5 26 30
```

3. Each named step below invokes [TestMarket](../stall-fabric/src/probe/java/codes/castled/stall/fabric/TestMarket.java). Delete the previous `probe-ok`, write the step name to a temporary file in the server directory, then rename it to `probe-step`. Wait for `probe-ok`. Stop on `probe-failed` or a timeout. Run `create`, wait two seconds, run `select`, wait 0.65 seconds and run `close`. The assertions check the two-step barter, reset the test stock and check the owner action.
4. Have OwnerProbe use `/stallbank type`, `/stallbank price 1 250` and `/stallbank price 2 375`. BuyerProbe uses `/stallbank card`. Run a fresh `cart` before each of `invalid-card`, `full`, `sold-out`, `insufficient` and `changed-price`. For the last case, set offer 2 to 475 after opening the cart, then restore 375 after the refusal. Check for zero goods and no transfer in each case.
5. Run `cart` then `reader`. BuyerProbe runs `/stallbank reclaim`. Run `verified`. A second tap must have no effect. Expected buyer balance 91.25, owner balance 8.75, buyer goods four diamonds and three gold ingots, remaining barrel stock 16 and 12.
6. Stop cleanly. On a fresh copy of this disposable instance, change only the completed order's phase to `PREPARED` in `world/stall-banking/`. Leave Allium's receipt, player data and barrel intact. Restart, reconnect and reposition both clients. Repeat the reclaim and `verified` step. The recovery run passed with the same goods and balances and a single completed order. This simulates a stale journal after a successful transfer. Do not modify a live order to force payment or recovery.

Before public use, check the actual glass, item scale, stock labels, preview, click targets, disconnect cleanup and claim access with rendered clients at narrow and wide aspect ratios. Repeat full-stack tests with the intended server mods, physical storage, normal authentication and backup process.

## Stall 1.0.6 compatibility checks

Use Java 25 and a separate test world per server. The following checks passed.

| Minecraft | Paper | Dedicated Fabric |
| --- | --- | --- |
| 26.4 | 71 (alpha) | Loader 0.20.1, API 0.169.4+26.4 |
| 26.4.1 | 72 (alpha) | Loader 0.20.1, API 0.169.5+26.4.1 |

- Boot each production jar and wait for `Done`. Check `stall`, `stall admin reload` and `stall list nobody` from the console, then stop cleanly. Check logs even when the process exits with code 0. Fabric can fail command registration during data loading and still exit successfully.
- Run the Paper server probe described below. Both builds logged `STALL_SERVER_CHECKS_PASS`.
- On Fabric, configure `market` as an alias before startup. Confirm `market admin give nobody 2` reaches the offline-player check and `stall token 0` fails the lower bound. Confirm a non-operator's command packet includes `token` and hides `admin`, and an admin gets matching owner names for `stall list`.
- A disposable Fabric test mod used a simulated player to check token returns, sign text, locked display slots, inventory and hotbar order, and a barrel purchase of three diamonds for two emeralds. The same item and menu checks passed on 26.1.2, 26.2 and 26.3. The probe is separate from the release jars.
- These checks did not include a connected client or new Spigot, Purpur or Folia builds.

## Earlier client rounds

Rounds one to four passed. The results are in [PLAN.md](PLAN.md#15-progress).

## Setup

- **Spigot / Paper / Folia:** put `Stall-Paper-<version>.jar` in a Spigot, Paper, Purpur or Folia 26.3 server's `plugins` folder.
- **Fabric:** put `Stall-Fabric-<version>.jar` and Fabric API for 26.3 in a dedicated server's `mods`
  folder. Fabric Loader 0.19.3 or newer.
- Join with a vanilla 26.3 client. Nothing goes on the client.

## Checklist

**One stack per slot**

- [X] Put 10 emeralds in an empty slot and shift-click it: it goes to 64, not 74, and the other slot stays
      empty.
- [X] Shift-click or left-click it again: the extra goes into the side's other slot, which then fills up
      to 64.
- [X] With both slots full, a further increase changes nothing. The most a side can ask for is 128.
- [X] Increasing a full second slot carries on in an empty first slot the same way.
- [X] If the other slot holds a different item, increasing a full slot changes nothing, and the other item
      stays.
- [X] Left-clicking with a stack of the same item onto a slot that has room fills it up to 64.
- [X] Items that stack lower follow their own stack: ender pearls stop at 16 per slot, swords at 1.
- [X] Shift-right-click still takes a stack off, never below 1.

**Paused shops** (corrected from round four)

- [X] Replace a shop's barrel: `/setblock <x> <y> <z> minecraft:air`, then
      `/setblock <x> <y> <z> minecraft:barrel`. Setting a barrel over an identical barrel does nothing,
      which is why the round-four instruction didn't work. A buyer's click now says the shop is paused,
      and the barrel stays shut.

## Known gaps

These are later milestones, not prototype bugs:

- While a shop is paused, only its owner or an operator can break its barrel or open it.
- A shop saved before this fix may still have a slot above one stack. It keeps trading that amount; editing
  the slot brings it back to a stack.

## Automated Spigot, Paper and Folia checks

The plugin is compiled against Spigot API 26.3, so ordinary plugin code cannot accidentally call Paper-only
methods. The item codec binds Minecraft's native 26.3 codec at enable time to keep the same item format
as Paper and Fabric. Unit tests include real Spigot-written items and token identity on Fabric.

Build optional server-test artifacts with Java 25:

```bash
./gradlew :stall-paper:serverTestArtifacts
```

On a separate, disposable Spigot 26.3 server, install these two files in `plugins/`:

- `stall-paper/build/libs/Stall-Paper-<version>-server-tests.jar`
- `stall-paper/build/libs/Stall-Server-Test-Probe-<version>.jar`

Remove any ordinary Stall jar from that test server first. The probe calls checks bundled with the
test-only Stall jar, then **stops the server**. A successful log contains `STALL_SERVER_CHECKS_PASS`;
failures contain `STALL_SERVER_CHECKS_FAIL` with the cause. Do not deploy either test jar to a live server.
The same checks run on Paper 26.3. On Folia they use its region and entity schedulers; the simulated-player GUI/trade checks are skipped because those proxies are not Folia entities.

Checks cover native item round trips (names, lore, damage, enchantments, custom data, potions and custom
stack sizes), old-item upgrades, future/unknown-item rejection, command permissions and amount bounds,
menu rendering and click cancellation, two-payment/three-reward purchases across both chest halves, repeated
clicks, failed trades leaving inventories unchanged, markers, hopper guards, chest joining/breaking, real
explosions, unavailable chest halves, large-barrel live inventory composition and extra-stock round trips,
extra-item drops, and orphan cleanup/refunds. Folia additionally verifies ownership rejection between chunks 8,192 blocks apart, region scheduling, and an entity callback returning to its own region. Player inventories
and clicks are simulated against real Bukkit inventories; this does not replace a vanilla-client test.

For cross-server item checks, start each test server with the same JVM property, for example
`-Dstall.test.exchangeDir=/tmp/stall-item-exchange`. Run Spigot, then Paper, then Spigot again. Each server
writes its items there and verifies every existing fixture, covering both migration directions. Use an
empty exchange directory when changing fixture definitions.

## Spigot client retest

- [ ] Obtain a token, turn a barrel into a shop, and restart: the shop and its offers reload.
- [ ] Configure two payment and two reward items; buy from a second vanilla client and check all quantities.
- [ ] Check shift-click, number keys, F, Q, double-click and drag in both menus; display items cannot escape.
- [ ] Check growing menus with an item on the cursor, ownership, permission limits and claim protection.
- [ ] Move a world between Spigot and Paper; offers, stock and token markers continue to work.


## Milestone 3 and Folia client round

The earlier one-stack and paused-barrel checks above were marked passed by the user. Keep those results;
these are new checks for the new lifecycle and scheduler behavior. Use a fresh world backup for each
platform move, and let an unmarked replacement barrel be placed before the ten-second cleanup sweep.

- [ ] On Spigot/Paper, Fabric and Folia: make a stocked shop, explode TNT beside it, and check that its
      barrel, offers and stock survive while ordinary nearby blocks are destroyed. Repeat with a creeper
      and a bed/respawn-anchor explosion where applicable.
- [ ] Remove a shop barrel with `/setblock ... air`. Within ten seconds while its chunk is loaded, its
      registry entry disappears, `shops/_orphaned/<id>.json` keeps its offers and the owner gets exactly one
      token through `/stall reclaim`. A creative-mode shop never refunds a token.
- [ ] Restart before claiming, claim, then restart again: the token cannot be claimed twice. A normal
      owner/admin removal must still return its token through the existing path.
- [ ] An unmarked replacement barrel pauses; an empty-hand sneak-click reactivates it through claim
      protection. A barrel marked for a different shop is not overwritten during orphan cleanup.
- [ ] Unload a shop chunk, or leave its world unavailable: no refund occurs and no chunks load just for
      reconciliation. Check removal on the next chunk load.
- [ ] On Folia, use two players in distant regions to create/edit/buy simultaneously. Check shop lists,
      permission caps, and both two-for-two inventories, with no thread-ownership exceptions in the log.
- [ ] Move/teleport away while a menu grows or another buyer trades. The old menu closes without moving
      its display items or cursor stack. Reopen the nearby shop and trade again.
- [ ] On Folia, an operator in one region gives tokens to a player in another and removes an offline or
      distant player's shop. Tokens arrive on the owner's entity thread or stay queued if they disconnect.

Automated verification covers Spigot 26.3 (BuildTools), Paper 26.3 build 193, Folia 26.3 build 5 and
Fabric Loader 0.19.3 / Fabric API 0.162.0+26.3 on a dedicated 26.3 server. Real Folia player interaction
and third-party claim-plugin behavior remain client checks; startup alone does not verify those paths.

## Stall 1.0.1 client round

Run on Fabric, Spigot/Paper and Folia with a vanilla client. These new checks are pending; the earlier
checked boxes describe the previous version, whose reward side had two slots.

- [ ] Configure all three rewards, including different items and three stacks of the same item. Check
      increment/decrement, shift-click, Q, F, drags, growing menus and exact buyer quantities. Restart.
- [ ] Create single/double chest and trapped-chest shops. Both halves open the same shop, share stock,
      block unauthorized access/breaking and hopper extraction, and survive explosions. Removing either
      half once returns one token and clears the remaining marker. Copper chests stay ordinary blocks.
- [ ] Join a chest to your own shop. Someone else cannot join theirs; sneaking places a separate chest.
      Check this alongside the server's claim plugin, including claim borders and chunk borders.
- [ ] Without `stall.barrel.large`, a barrel stays 27 slots, including for operators. Grant the permission
      through LuckPerms; a new or existing barrel shop opens 54 slots on its owner's next normal click.
- [ ] Stock all 54 slots using shift-click, number keys and drags. Buyers use items in the extra slots,
      payments fit in either half, and a failed trade changes nothing. Hoppers/comparators see only the
      ordinary 27. A protected owner's click still respects the claim plugin.
- [ ] Restart and unload/reload the chunk with extra items stored. Counts and custom item data survive.
      Remove the permission: the existing large barrel stays large. Check concurrent owners/buyers on Folia.
- [ ] `/stall remove` refuses while extra slots contain items. Empty them and remove; it succeeds. Breaking
      a stocked large barrel drops every extra item and one token, without leaving an open usable view.
- [ ] Before switching between Fabric and Spigot/Paper or uninstalling Stall, empty extra slots. Ordinary
      stock and shop files still migrate; block attachments use different formats on the two platforms.
- [ ] Keep older two-reward barrel files readable; new third-reward/chest/large-barrel shops use schema 2.
      Rolling back to Stall 1.0.0 leaves those newer files untouched.

## Stall 1.0.4 client round: message settings and token hint

Run on Fabric and Spigot/Paper (and Folia if available) with two vanilla clients, a buyer and an owner.
Set `trades.notify-owner: true` in `config.yml` for the sale checks and `/stall admin reload`.

- [ ] Buy once: "Trade complete." appears. `/stall messages purchases`, buy again: the trade happens with
      no message, and a failed trade (empty the shop) still explains why. Run it again: the message returns.
- [ ] As the owner, `/stall messages sales`: the buyer's purchases no longer tell you. Run it again: they do.
      With `notify-owner: false`, turning sale messages on adds the note that the server doesn't send them.
- [ ] `/stall messages` with both on turns both off; with one off turns both off; with both off turns both
      on. `/stall messages <tab>` offers `purchases` and `sales`; another word shows the usage message.
- [ ] Restart the server: each player's choices are kept (`player-settings.json` beside `config.yml`).
- [ ] Hold a token and right-click air, grass, stone and a crafting table: the two-line hint appears, at
      most once every 3 seconds even while holding right-click. The crafting table still opens.
- [ ] Right-click a barrel or chest with the token, normally and while sneaking: a shop is made and no hint
      follows. A disabled container type still gives its own message, not the hint. A container in a claim
      you can't open gives only the claim plugin's message.
- [ ] A token in the off hand, or an ordinary piece of paper, gives no hint. Set `prefix` and make
      `shops.token-hint` three lines: every line has the prefix. Set it to `""`: nothing is sent.
- [ ] Start 1.0.3's `lang.yml` (config-version 2, with your own help lines) on this build: the file moves to
      config-version 3, keeps your lines, adds the `/stall messages` help line and keeps a `lang.yml.bak`.

## Shop signs and displays

Run on Fabric and Spigot/Paper (and Folia if available) with two vanilla clients, an owner and a buyer.
Server-side checks already cover the permission refusal, a protected container, linking without a token
and removal leaving the real sign alone; these cover what only a client shows.

- [ ] Without `stall.create.sign`, write `[Stall]` on a sign: the permission message appears and clicking
      a container does nothing special. With it, write `[Stall]` and right-click a touching barrel within
      30 seconds: a shop opens, no token is used, and removing it hands no token back.
- [ ] Click a container that is not touching the sign, or wait 30 seconds: no shop is made. Inside a claim
      where you cannot open containers, the claim plugin refuses the click and no shop is made.
- [ ] Both players see `[Stall]`, the owner's name, the item count and the stock on the linked sign. After
      three seconds the count line scrolls "Selling …" with every listed reward item, then repeats.
      Clicking the sign opens the owner menu for the owner and the buyer menu for the buyer.
- [ ] A token shop with air above it shows the same text on a sign only clients see. Walk away (over 12
      blocks) and back: the virtual sign disappears and returns; placing a block above hides it.
- [ ] Change offers and stock: the count, list and stock follow within a second for both players.
- [ ] Set `signs.display: false`, `/stall admin reload`: real signs show their written text again and no
      virtual signs appear. Restore it, set `signs.token-display: false`: only the virtual signs go.
      `signs.scroll-items: false` keeps the count steady; `signs.creation: false` stops new sign shops.
- [ ] Edit `signs.line-1`..`line-4` (move `{items}` to another line, change colors) and reload: the new
      layout shows and scrolling follows the `{items}` line.
