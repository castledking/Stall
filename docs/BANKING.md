# Stall-Banking • Fabric development preview

This optional addon uses server-side currency, one ordinary barrel per shop and the receipt-enabled Allium native economy. Use an isolated test world first. The verified runtime is dedicated Fabric 26.4 with Java 25. This build of Allium declares compatibility through 26.4. Allium's Bukkit plugin and its other economy backends are outside this adapter.

## Setup

1. Install matching Fabric API, `Stall-Fabric-1.1.0-dev.1.jar`, `Stall-Banking-Fabric-1.1.0-dev.1.jar` and the receipt-enabled `Allium-Fabric-1.0.7-dev.1.jar` in the server's mods folder. Replace earlier copies. Both shared libraries are included. The base mod works without banking.
2. Copy [banking.properties](examples/banking.properties) to `config/stall-banking/` or let it be created. Currency is a display prefix. Prices and the order ceiling are integral hundredths of a currency unit. The ceiling also limits individual prices. Use a vanilla item ID for the reader. Restart to apply changes.
3. Leave authenticated mode enabled. The offline override exists for isolated tests. An untrusted offline client can assume another identity. Card checks rely on authenticated player UUIDs. Never offer the test override to the public.
4. Check for `Stall-Banking ready with Allium native transfers`. Missing Allium, an older API, an active external backend, untrusted login mode, invalid configuration or an unreadable journal must be resolved before use. No Vault bridge is needed. Existing banking shops fail closed if their provider is missing. To uninstall, resolve pending transactions and convert shops back first.

## Play

| Who | Action |
| --- | --- |
| Owner | Open a standard 27-slot barrel shop's dashboard. Choose **Item trading** to switch to banking, or use `/stallbank type` while aiming at it. A double chest, shulker, special container or barrel with virtual slots cannot be enrolled. |
| Owner | Use **Edit offers** to set products. Item costs remain stored for switching back. Banking ignores barter costs. Use the pricing control or `/stallbank price 1 250` to charge 2.50 for the first reward set. Empty or unpriced rewards cannot be bought. Change the price after editing a product if its value changed. |
| Buyer | Use `/stallbank card` with a free slot. Hold the new card in the main hand. One card ID is active per account. Issuing another revokes all previous copies. Use `/stallbank revoke` after loss. No balances or prices are stored on the card. Another player cannot spend with a copied or stolen card. |
| Buyer | Open the barrel or use `/stallbank cart`. Each row previews up to three products. Use − and + to select 0–64 sets. Review the gold total. Select the reader in the bottom-right slot to confirm. Alternatively select the compass, close the cart and tap the same barrel with your card within 30 seconds. A reviewed cart contains no owned goods and expires on disconnect. |
| Either | `/stallbank history` lists up to ten recent entries involving your account. Check the phase before interpreting the amount. `/stallbank reclaim` retries settled deliveries after making room. It cannot initiate a payment. |

`stall.banking.manage`, `stall.banking.buy` and `stall.banking.card` default to allowed. The manager must own the shop. The buyer needs `stall.use` and cannot pay their own shop. An owner without banking permission retains ordinary Stall controls. Card revocation and pending delivery recovery remain accessible to the account holder. The card reader belongs to the barrel's shop ID. A configured reader also appears beside the glass when the showcase can render.

## Transaction and recovery contract

One server process owns both stores. The Fabric adapter runs each checkout on its server thread. It rereads account ownership, card, permission, proximity, container marker, shop mode, revision, offer IDs, quantities, prices and all affected stock slots. It plans the whole cart on a single copy, including overlapping rewards, and verifies storage capacity before charging. Preview slots reject pickup, shift movement, number swaps, offhand swaps, drag, clone, throw and double-click transfers. The cart consumes its submission ID on confirm. A repeated click cannot submit it again.

| Phase in `<world>/stall-banking/<uuid>.order` | Meaning and recovery |
| --- | --- |
| PREPARED | The immutable receipt ID, buyer, seller, shop, lines, prices and exact source slot changes reached disk. Only the first execution may initiate the payment. Reopening an interrupted record asks Allium for this receipt. |
| CANCELLED | Allium definitively declined or a read-only reconciliation proved no transfer exists. No goods move. |
| PAID | Allium confirmed both balance changes. Match the recorded stock or its barrel receipt before proceeding. A mismatch locks the shop for investigation. |
| RESERVED | The recorded stock was deducted. Goods remain a durable claim until the matching buyer has room. Delivery can resume after login. |
| COMPLETE | The whole delivery and its player receipt were applied. A later restart checks saved cursors in transaction order, including completed entries, in case a vanilla save lagged behind the journal. |

Allium serializes access to `plugins/Allium/economy.properties`. Both balance changes and the ID-bound result are in the same atomic file replacement. A reused ID with different terms fails. An exception is an unknown outcome. Recovery queries the same ID and never sends a fresh transfer on a timeout. Delivery and stock are separate Minecraft save units. Each stores a monotonic cursor in its own persistent attachment. A later cursor includes all earlier committed operations for that participant. Never advance past a gap. Completed records and provider receipts are required recovery data. There is no automatic pruning yet.

**Operational limits.** The native balance update is atomic within one server. There is no distributed transaction spanning the filesystem, player files, world saves and external plugins. Do not run concurrent writers or combine inventory-sync, independent player resets or partial rollbacks with this preview. The stock log assumes no external plugin mutates the barrel behind Stall. A crash that loses a newer stocking action can leave an order requiring manual reconciliation. Synchronous durable writes, the full native properties file and retained order history are intended for modest traffic pending profiling. Do not enable for a public economy before power-loss tests and backup/restore drills.

**Operator procedure.** Stop new sales, record the affected order ID and preserve a coherent backup of player data, chunks, Stall, Stall-Banking and Allium. Compare the order terms and phase with `transfer.<uuid>` in the native ledger. If the provider is unreachable, restore it first. If an expected barrel is unloaded, load that shop normally. When the recorded source slots no longer agree and no withdrawal receipt exists, keep the shop locked. Reconcile against inventory history and the matched backup before restoring stock. Never erase the journal, reset cursors, issue manual goods or retry a charge blindly. If exact restoration is impossible, an operator must establish whether payment and delivery occurred, then arrange a documented reversal against the same account pair if necessary. There is no automatic reversal of ambiguous records. A future non-atomic provider needs durable debit and credit receipts, lookup of each leg, an independently idempotent reversal ID and a manual hold on uncertain results. The current adapter rejects such a provider.

## Extension boundary

* `stall-core` owns `Management.Control`, `MenuRenderer<P,I>`, `MarketExtension<P,I>`, `Shop`, `Appearance`, `Screen` and the barter planner. Renderers return false when they cannot open. They do not own balances or copy previews into a player's inventory.
* Register a distinct shop type once through `StallFabric.market().register(extension)`. Return controls only when the provider is available and the viewer may use them. Slots 32 and 34 are used by banking. Pick stable action IDs. The host validates access again before dispatch. `indicator` supplies the optional reader icon. `useReader` handles a prepared physical checkout. `locked` is the fail-closed recovery hook.
* Register a new renderer through `registerRenderer("NAME", renderer)`. Select it via `menu=NAME`. Resolve the live shop, use `controls` and `manage` for current owner actions and call `buy` with the displayed revision and offer UUID for barter. Clean up all sessions on exit and addon unload. Existing Bukkit controls use the common model. External runtime registration is currently Fabric-specific.
* `stall-banking` is platform-neutral. Implement `EconomyProvider.settle` with a definitive lookup contract and `Checkout.Inventory` with idempotent reservation and delivery. The Fabric jar supplies the card registry access, UI, permissions, NBT codec, receipt attachments and Allium adapter. Bank records in `accounts.json` contain active card IDs and prices keyed by offer ID. Treat them as private server data.
