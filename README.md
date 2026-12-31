# NexAuctionHouse

![NexAuctionHouse marketplace banner](assets/NexAuctionHouse-banner.png)

A modern, secure Auction House plugin for Paper and Folia servers, with fixed prices and real
bidding. Tested end-to-end on Paper 1.21.4 and Paper 26.2, with performance and player experience
in mind.

**[Download](https://www.spigotmc.org/resources/137655/)** ·
[Features](#features) ·
[Installation](#installation) ·
[Commands](#commands) ·
[Permissions](#permissions) ·
[Configuration](#configuration) ·
[Upgrading to 1.1.0](#upgrading-to-110)

<p align="center">
  <img src="assets/NexAuctionHouse-overview.png" width="854" alt="The menus of NexAuctionHouse: auction house, bidding, item preview, categories, search and sorting, currencies, staff logs and themes">
</p>

## Features

- **Full Auction System** — List, browse, buy, and cancel auctions through an intuitive GUI
- **Bid / Auction System** — Create auctions with `--bid` flag. Players bid in real-time with anti-snipe protection. Automatic winner determination and loser refunds on expiry
- **Favorites / Watchlist** — Shift+click any listing to add it to your favorites. Get notified when favorited items are sold, cancelled, or expire. Configurable per-player favorite limit
- **Price History & Statistics** — View personal buy/sell history with `/ah history`. Average market price per item is calculated from completed sales in a configurable rolling window and displayed in item tooltips. Admin stats GUI includes top sellers, most expensive sales, and daily volume
- **Item Preview System** — Right-click any listing to open a detailed preview GUI. Shows full enchantment list, attribute modifiers, durability, custom item info, and average market price. The contents of shulker boxes, filled chests and barrels, and bundles are displayed in-GUI. Written book pages can be browsed. Armor pieces show their slot position visually. Preview works from all GUIs (main menu, favorites, admin, history)
- **Notification Preferences** — Per-player notification settings stored in database. Toggle individual settings in the configurable GUI or use `/ah notifications on|off|toggle`. The complete notification system also has a global master switch
- **Auto-Relist** — Automatically relist expired auctions with `--autorelist` flag. Configurable max relist count and optional cost percentage. Relist counter displayed in item lore. Discord webhook notification on auto-relist. Falls back to normal expired flow when relist limit is reached or seller has insufficient balance. Permission-gated with `nexauctions.autorelist`
- **Bulk Operations** — Select multiple inventory items for listing at once via `/ah sell-all <price>` or the GUI "Bulk Sell" button. Listing limit enforced per batch. Admin clear operations support `--player=<name>` and `--all` flags for targeted or global auction removal
- **Advanced Blacklist** — Enchantment-based blacklist blocks items and books with specific enchantments. NBT tag blacklist blocks items with specific PersistentDataContainer keys, for example gear another plugin marked as its own. Blocked items are also found inside shulker boxes and bundles. Per-material price limits enforce min/max price overrides per material. World-based blacklist disables the auction house in specific worlds. Whitelist mode only allows explicitly listed materials. Admin Blacklist GUI (`/ah admin blacklist`) for visual management of all blacklist settings
- **Bundle System** — Create bundle listings containing multiple items for a single price via `/ah bundle <price>`. Creation and preview layouts are configurable, and bundle listings use a distinct chest symbol
- **Staff Logs** — `/ah admin logs [player]` shows who listed, bought, bid on, removed and collected what, newest first, with filters and a player search. Staff with `nexauctions.admin.take` can take a copy of a logged item, for example to give back something lost; that is logged as well
- **Item Size Limit** — Items that hold too much data, such as shulker boxes full of written books, cannot be listed, so nobody can make the menu slow for everybody else (`general.max-item-size-kb`)
- **Buttons with Actions** — Any button of any menu can run commands, send messages, play sounds or open another menu, and you can add buttons of your own
- **Migration Tool** — Seamlessly migrate data from other auction house plugins via `/ah admin migrate <plugin>`. Supports AuctionHouse (klip), CrazyAuctions, zAuctionHouse, and AuctionMaster. Transfers active listings, expired items, and transaction logs. Automatic database backup before migration. Detailed migration report with counts and error tracking. Confirmation prompt prevents accidental data imports
- **Search & Sort** — Search auctions by item name, material, or seller on a sign, in an anvil or in chat. `/ah view <player>` shows everything one player sells. Sort by price, date, or name with a single click
- **Multi-Economy Support** — Vault, PlayerPoints, TokenManager, CoinsEngine, GemsEconomy, EcoBits, UltraEconomy, the experience of the players, and any other plugin that has a balance placeholder and commands to give and take its currency. Multiple economies active simultaneously with per-listing currency selection
- **Offline Player Sync** — Queued revenue delivery and item returns when players log in. No money or items lost while offline
- **Configurable GUI** — Every menu, including the admin menus, is a YAML file: title, size, slots, buttons, lore, filler. Buttons support glow, amount, item flags, custom model data and item models. A mistake in a file is reported in the console and never keeps a menu from opening
- **Category Filtering** — Browse auctions by material type (Blocks, Food, Weapons, Armor, etc.), and make categories of your own by item name or by the ID of an item from another plugin
- **Pagination** — Smooth page navigation for large auction lists
- **Anti-Dupe Protection** — Click cooldowns, cursor protection, and shadow GUI logic mitigate common duplication and double-click exploits
- **Update Notice** — Asks SpigotMC twice a day for the newest version number and tells the console and players with `nexauctions.update` when there is one. Nothing is downloaded or sent; `update-checker.enabled: false` turns it off
- **Tax System** — Configurable sale tax with per-permission overrides (`nexauctions.tax.<rate>`)
- **VIP Permissions** — Per-group listing limits (`nexauctions.limit.<count>`) and auction duration (`nexauctions.time.<hours>`). `/ah admin limit` gives a single player more, also from a store or a crate
- **Networks** — Several servers can share one auction house through MySQL or MongoDB and Redis. Sellers get their money at once, whichever server they are on
- **Folia Support** — Runs on Folia, where players in different parts of the world are handled by different threads
- **Blacklist** — Block specific materials and lore keywords from being listed
- **Multi-Language** — Ships with English and Turkish texts and menus; add your own by dropping a YAML file in `lang/`. Items without a custom name are shown in the language of each player's game
- **Dual Database** — SQLite out of the box, MySQL/MariaDB for networks
- **Expired Item Recovery** — Expired and cancelled items are stored and can be collected later
- **Offline Notifications** — Players are notified on join about pending revenue and uncollected items
- **Discord Webhooks** — Send listing, sale, and cancellation notifications to a Discord channel
- **PlaceholderAPI** — Expose auction data to scoreboards, holograms, and other plugins
- **Admin GUI** — Admins can browse all auctions and force-remove any listing, returning the item to the seller
- **Custom Item Compatibility Hooks** — Detection hooks for ItemsAdder, Oraxen, Nexo, MMOItems, MythicMobs/Crucible, ExecutableItems, EcoItems/EcoArmor/Talismans, Slimefun, ModelEngine, HeadDatabase, CrazyEnchantments, ExcellentEnchants, and NexEngine/NexItems. Actual compatibility depends on the installed third-party plugin version
- **Crash Protection** — Cursor items are persisted to database in real-time. Server crashes, kicks, and timeouts cannot cause item loss. Rescued items are automatically returned on next login

## Requirements

- Paper 1.21 or newer; Paper 1.21.4 and 26.2 are the verified release targets
- Java 21 for Paper 1.21.x; Java 25 for Paper 26.2
- Folia is supported (tested on 1.21.11). Vault itself does not run on Folia, so use a fork of it that does, or another currency
- At least one economy: Vault, PlayerPoints, TokenManager, CoinsEngine, GemsEconomy, EcoBits, UltraEconomy, `experience` (needs no plugin) or `custom` (needs PlaceholderAPI)

### Optional
- [Vault](https://www.spigotmc.org/resources/vault.34315/) + an economy provider (EssentialsX, CMI, etc.)
- [PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/)
- [PlayerPoints](https://www.spigotmc.org/resources/playerpoints.80745/)
- [TokenManager](https://www.spigotmc.org/resources/tokenmanager.8610/)
- [CoinsEngine](https://www.spigotmc.org/resources/coinsengine.84121/) (multi-currency)
- [GemsEconomy](https://www.spigotmc.org/resources/gemseconomy.19655/) (multi-currency)
- [EcoBits](https://www.spigotmc.org/resources/ecobits.94672/) (multi-currency)
- [UltraEconomy](https://www.spigotmc.org/resources/ultraeconomy.83374/) (multi-currency)
- [HeadDatabase](https://www.spigotmc.org/resources/head-database.14280/)
- [ItemsAdder](https://www.spigotmc.org/resources/itemsadder.73355/)
- [Oraxen](https://www.spigotmc.org/resources/oraxen.72448/) / [Nexo](https://www.spigotmc.org/resources/nexo.93464/)
- [MMOItems](https://www.spigotmc.org/resources/mmoitems.39267/)
- [MythicMobs](https://www.spigotmc.org/resources/mythicmobs.5702/) / [MythicCrucible](https://www.spigotmc.org/resources/mythiccrucible.91404/)
- [ExecutableItems](https://www.spigotmc.org/resources/executableitems.77578/)
- [EcoItems](https://www.spigotmc.org/resources/ecoitems.94648/) / [EcoArmor](https://www.spigotmc.org/resources/ecoarmor.94648/) / [Talismans](https://www.spigotmc.org/resources/talismans.94648/)
- [Slimefun](https://github.com/Slimefun/Slimefun4)
- [ModelEngine](https://www.spigotmc.org/resources/conxeptworks-model-engine.79477/)
- [CrazyEnchantments](https://www.spigotmc.org/resources/crazyenchantments.16470/)
- [ExcellentEnchants](https://www.spigotmc.org/resources/excellentenchants.61693/)

## Installation

1. Drop `NexAuctionHouse.jar` into your `plugins/` folder
2. Start or restart the server
3. Edit `plugins/NexAuctionHouse/config.yml` to your liking
4. Customize language in `plugins/NexAuctionHouse/lang/en.yml`
5. Adjust GUI layouts in `plugins/NexAuctionHouse/gui/`
6. `/ah reload` to apply changes

## Commands

| Command | Description | Permission |
|---|---|---|
| `/ah` | Open the auction house | `nexauctions.use` |
| `/ah help` | List the commands you may use | — |
| `/ah search <keyword>` | Search auctions by keyword | `nexauctions.use` |
| `/ah view <player>` | See everything a player sells | `nexauctions.use` |
| `/ah sell <price>` | List the item in your hand | `nexauctions.sell` |
| `/ah sell <price> <currency>` | List with a specific currency | `nexauctions.sell` |
| `/ah sell <price> --bid` | List as a bid auction | `nexauctions.sell` |
| `/ah sell <price> <currency> --bid` | Bid auction with specific currency | `nexauctions.sell` |
| `/ah sell-all <price> [currency]` | Open bulk sell GUI to list multiple items | `nexauctions.sell` |
| `/ah bundle <price> [currency]` | Create a bundle listing from inventory | `nexauctions.bundle` |
| `/ah favorites` | View your favorites list | `nexauctions.use` |
| `/ah history` | View your transaction history | `nexauctions.use` |
| `/ah history <player>` | View a player's history (admin) | `nexauctions.admin` |
| `/ah expired` | View & collect expired items (also available inside My Listings) | `nexauctions.use` |
| `/ah notifications [on\|off\|toggle]` | Open preferences or toggle all notifications | `nexauctions.use` |
| `/ah theme [name]` | Choose the look of the menus | `nexauctions.use` |
| `/ah admin` | Open admin panel | `nexauctions.admin` |
| `/ah admin search <player>` | Admin panel with one player's listings | `nexauctions.admin` |
| `/ah admin remove <id>` | Remove one auction | `nexauctions.admin` |
| `/ah admin stats` | Market statistics | `nexauctions.admin` |
| `/ah admin logs [player]` | See who listed, bought and removed what | `nexauctions.admin` |
| `/ah admin limit <player>` | See how many listings a player can have | `nexauctions.admin` |
| `/ah admin limit <player> give\|take <number>` | Give a player more listings, or fewer | `nexauctions.admin` |
| `/ah admin limit <player> reset` | Back to the limit of the permissions | `nexauctions.admin` |
| `/ah admin clear --all` | Clear all auctions | `nexauctions.admin` |
| `/ah admin clear --player=<name>` | Clear a player's auctions | `nexauctions.admin` |
| `/ah admin blacklist` | Manage blacklist settings GUI | `nexauctions.admin` |
| `/ah admin migrate <plugin>` | Migrate data from another AH plugin | `nexauctions.admin` |
| `/ah reload` | Reload all configs | `nexauctions.reload` |

Prices can be typed as `1500`, `1,500.50`, `1.500,50`, `2k` or `1.5m`.

**Aliases:** `/auctionhouse`, `/nexah`

## Permissions

| Permission | Description | Default |
|---|---|---|
| `nexauctions.use` | Access the auction house | `true` |
| `nexauctions.sell` | List items for sale | `true` |
| `nexauctions.bundle` | Create bundle listings | `true` |
| `nexauctions.autorelist` | Automatically relist eligible expired auctions | `true` |
| `nexauctions.admin` | Access admin panel | `op` |
| `nexauctions.admin.take` | Take a copy of an item out of the logs | `op` |
| `nexauctions.reload` | Reload configuration | `op` |
| `nexauctions.update` | Be told on join when a newer version is available | `op` |
| `nexauctions.bypass.blacklist` | Bypass blacklisted items | `op` |
| `nexauctions.bypass.world` | Use AH in disabled worlds | `op` |
| `nexauctions.bypass.tax` | Bypass sale tax | `false` |
| `nexauctions.limit.<number>` | Custom listing limit | — |
| `nexauctions.time.<hours>` | Custom auction duration | — |
| `nexauctions.tax.<rate>` | Custom tax rate | — |

## PlaceholderAPI Placeholders

| Placeholder | Description |
|---|---|
| `%nexauction_total_listings%` | Total active listings on the server |
| `%nexauction_player_listings%` | Number of the player's active listings |
| `%nexauction_player_limit%` | Player's listing limit |
| `%nexauction_player_expired%` | Number of expired items waiting for the player |
| `%nexauction_player_tax%` | Player's tax rate |
| `%nexauction_player_total_sales%` | Player's total completed sale count |
| `%nexauction_player_total_revenue%` | Player's total revenue earned |
| `%nexauction_player_total_purchases%` | Player's total purchase count |
| `%nexauction_avg_price_<MATERIAL>%` | Average completed-sale price for the configured rolling window |

## Configuration

### Economy Providers

Multiple economy providers can be active at the same time. Players choose their currency when listing:

```yaml
economy:
  providers:
    vault:
      enabled: true
      display-name: "Money"
      currency-name: "money"
    playerpoints:
      enabled: false
      display-name: "Points"
      currency-name: "points"
    coinsengine:
      enabled: false
      display-name: "Gems"
      currency-name: "gems"
      plugin-currency: "gems"  # Currency ID from CoinsEngine config
```

Supported providers: `vault`, `playerpoints`, `tokenmanager`, `coinsengine`, `gemseconomy`, `ecobits`, `ultraeconomy`, `experience`, `custom`

For multi-currency plugins (CoinsEngine, GemsEconomy, EcoBits, UltraEconomy), set `plugin-currency` to match the currency ID in that plugin's config.

`experience` counts the experience of the players in points; 30 levels are 1,395 points.

`custom` works with every plugin that shows the balance in a placeholder and has commands for it.
Copy the section under a new name for each currency:

```yaml
    souls:
      type: custom
      enabled: true
      display-name: "Souls"
      currency-name: "souls"
      balance-placeholder: "%souls_amount%"   # a plain number, without "k" or a symbol
      give-command: "souls give {player} {amount}"
      take-command: "souls take {player} {amount}"
      decimals: false        # whether amounts such as 1.5 are possible
      works-offline: false   # false: sellers who are away get paid when they join
```

Add `format: "{amount} coins"` to any provider to choose how its prices are written. The number
style (`1,000.50` or `1.000,50`) follows `general.number-locale`.

### Database (MySQL)

```yaml
database:
  type: mysql
  mysql:
    host: localhost
    port: 3306
    database: nexauctionhouse
    username: root
    password: 'yourpassword'
    use-ssl: false
    allow-public-key-retrieval: false
```

MySQL 8+ may require `allow-public-key-retrieval: true` when TLS is disabled and
the account uses `caching_sha2_password`. Only enable it on a trusted network;
prefer `use-ssl: true` for remote database connections.

### Discord Webhooks

```yaml
discord:
  enabled: true
  webhook-url: 'https://discord.com/api/webhooks/...'
  colors:
    sale: 5763719
    listing: 3447003
    cancel: 15548997
    admin: 16776960
```

Webhook titles, descriptions, field labels, and placeholders are editable under
`lang/<language>.yml` in the `discord-webhook` section. Turkish defaults are included.

### GUI customization

Every menu has its own file in `plugins/NexAuctionHouse/gui/`. On the first start they are
created in the language set by `general.language` (English or Turkish). When you change the
language later, the menus and themes you have not edited change with it on `/ah reload`. To get
the bundled version of a menu again, delete its file and run `/ah reload`.

A button can have these keys:

```yaml
refresh:
  slot: 49
  material: SUNFLOWER
  amount: 1
  name: "<green>Refresh"
  lore:
    - "<gray>Refresh the auction list."
  glow: true                       # enchantment glint
  custom-model-data: 1001          # a number, or a list of texts for 1.21.4+ item models
  item-model: "myserver:refresh"   # 1.21.4+
  flags: [HIDE_ATTRIBUTES]
  theme-button: confirm            # takes the icon from the player's theme instead
```

With `actions` a click runs what you write there instead of the button's own function. A section
with a name of your own, a free slot and `actions` becomes a new button:

```yaml
buttons:
  warp-shop:
    slot: 8
    material: ENDER_PEARL
    name: "<gold>Player Shops"
    actions:
      - "[close]"
      - "[player] warp shops"
      - "[sound] entity.enderman.teleport 1 1"
```

| Action | What it does |
|---|---|
| `[player] command` | The player runs the command |
| `[console] command` | The console runs the command |
| `[message] text` | Sends the player a message |
| `[sound] name volume pitch` | Plays a sound |
| `[menu] name` | Opens `main-menu`, `categories`, `my-auctions`, `favorites`, `history`, `expired`, `notifications`, `theme-select`, `admin`, `admin-stats` or `blacklist` |
| `[refresh]`, `[close]` | Loads the menu again, closes it |
| `[default]` | What the button does without `actions` |

`{player}` is the name of the player. Placeholders of PlaceholderAPI work as well.

A category in `gui/categories.yml` shows an item when one of its rules fits: `filter` (part of the
material name), `filter-type` (`block`, `food`, `misc`), `item-names` (`"*Excalibur*"`) or
`custom-items` (`"itemsadder:ruby_*"`).

Texts use [MiniMessage](https://docs.advntr.dev/minimessage/format.html). For every configured
`filler` section, `use-theme: true` follows the player's selected theme. Set it to `false`
to force that GUI's configured `material`. If a button is removed, omit its section and
either leave `filler.slots` unset (all empty slots are filled) or add the vacated slot to
`filler.slots`. A menu title without a colour of its own takes `title-color` from the theme.

Average market price is based only on completed `SALE` transactions. Configure its lookback
with `stats.average-price-window-days`; active listings do not influence the value.

### Tax System

```yaml
tax:
  enabled: true
  default-rate: 10.0
```

Override per-group with the permission `nexauctions.tax.<rate>` (e.g. `nexauctions.tax.5` for 5%).

## Upgrading to 1.1.0

Existing configuration, language, theme and menu files keep working and are not overwritten; new
messages use the bundled texts until you add them to your file. Things that behave differently:

- `/ah sell` leaves the item in the player's inventory until the sale is confirmed.
- `general.expired-item-keep-days` had no effect before. It now deletes expired and cancelled
  items nobody collected, starting that many days after the update. Set it to `0` to keep them.
- The database gets two new columns (`currency` and `amount` in `transaction_logs`), one table
  (`extra_listings`) and three indexes by itself.
- The admin, bulk sell, theme, listing management and blacklist menus have files in `gui/` now.
- All menus have a new layout: four full rows of listings, and page, back and close buttons that
  stay in the same place everywhere. Your existing menu files keep the old one. To get the new
  layout, delete the files in `gui/` and run `/ah reload`.
- The bundled preview shows all 27 places of a shulker box; the old one hid the last six. If you
  keep your `gui/preview.yml`, add the missing `shulker-item-slots`.
- An empty whitelist in whitelist mode allows nothing. Before, it allowed everything.
- Relisted items run for as long as their first listing instead of the default duration.
- The seller is told when a listing was not sold, and everybody is told when an item could not
  fit into the inventory and waits in `/ah expired`.
- Items larger than 50 KB can no longer be listed; see `general.max-item-size-kb`.
- Searching still asks in chat until you add `search-input: sign` (or `anvil`) to the `general`
  section of your `config.yml`. New installations use the sign.
- To get the button for the staff logs into an existing `gui/admin.yml`, copy the `logs` section from
  the bundled file. `/ah admin logs` works without it.
- The server asks SpigotMC for the newest version number; see `update-checker` in `config.yml`.

## Building from Source

```bash
./gradlew shadowJar
```

The output jar will be in `build/libs/`.

## License

All rights reserved. This plugin is proprietary software by Nexuby.
