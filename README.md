# LandClaim

Chunk-based land claims for Paper servers, with a protection engine, an audit log and rollbacks.

Claim the chunk you stand on. Chunks that touch each other along an edge form one land; claiming a chunk between two of your
lands merges them, releasing a chunk in the middle splits a land again. Everything is stored in MariaDB or SQLite.

## Features

- **Lands from chunks** – side-connected chunks form one land. Merges and splits happen automatically and ask for confirmation
  when settings would be lost.
- **Roles and permissions** – owner, manager, member and visitor with configurable permissions per role, per land and per member.
- **Flags and settings** – PvP, explosions, mob griefing, fire spread, liquid flow, hoppers, redstone, mob spawning, visitor
  interactions and crop trampling can be toggled per land (and locked by the server).
- **Protection** – building, containers, doors, redstone, entities, pistons, liquids, TNT and projectiles crossing land borders.
- **Limits** – number of lands and chunks per player through permissions; administrators can bypass them.
- **Menus** – chest GUIs for lands, members, bans, roles, flags, settings and visiting other players' lands.
- **Particle borders** – `/claim map` draws the outer border of connected chunks, visible from high above.
- **Audit log and rollback** – every change inside a land is logged; roll back by player, time or radius with preview,
  confirmation and undo.
- **Visiting** – `/claim visit <player>` for public lands, including offline owners; bans and kicks keep unwanted visitors out.
- **Inactivity cleanup** – lands of players who have not been online for 30 days (configurable) are released.
- **Multiple servers** – several servers can share one MariaDB database and stay in sync.
- **Translations** – German and English, editable in `plugins/LandClaim/lang`.

## Requirements

| | |
| --- | --- |
| Server | Paper 26.3 (Folia is not supported) |
| Java | 25 |
| Database | MariaDB (tested with 11.4) or SQLite (a file in the plugin folder) |

Optional: [LuckPerms](https://luckperms.net) (limits of offline players), [PlaceholderAPI](https://www.spigotmc.org/resources/6245/),
[BlueMap](https://bluemap.bluecolored.de).

All libraries (Kotlin, the database drivers, [Qavlen](https://github.com/QuadrixYT18/Qavlen)) are downloaded by the server on
the first start or bundled in the jar.

## Installation

1. Download `LandClaim-<version>.jar` from the [releases](https://github.com/QuadrixYT18/LandClaim/releases) page.
2. Put it into the `plugins` folder and start the server once.
3. Edit `plugins/LandClaim/config.yml`: choose the database (see below) and the limits.
4. Restart the server. `/claim admin reload` applies most other changes without a restart.

A broken `config.yml` is rejected with a list of the invalid values; the previous values stay active.

## Database

SQLite is the simplest option for a single server:

```yaml
database:
  type: SQLITE
  database: landclaim.db   # file inside plugins/LandClaim
```

MariaDB is required when several servers share their lands:

```yaml
database:
  type: MARIADB
  host: localhost
  port: 3306
  database: landclaim
  username: landclaim
  password: change-me
sync:
  enabled: true
  server-id: survival-1   # unique per server
```

The schema is created and migrated automatically. If the claims cannot be loaded at startup, LandClaim enters a lockdown: only
players with `landclaim.admin.lockdown` can join, so nothing is built on unprotected land.

## Configuration

`config.yml` is commented and validated on load. The main sections:

| Section | Purpose |
| --- | --- |
| `database`, `sync` | Storage and multi-server synchronisation |
| `limits` | Default number of lands and chunks without `landclaim.limit.*` permissions |
| `worlds` | Which worlds allow claims, per-world overrides, spawn protection |
| `claims` | Merge behaviour, confirmation timeout, name length, default land name |
| `flags`, `wilderness-flags` | Flag defaults, which flags land managers may change, rules outside of claims |
| `roles` | Default permissions of manager, member and visitor |
| `protection` | Detailed protection rules |
| `teleport` | Warmup and cooldown of `/claim home` and `/claim visit` |
| `bulk-claims` | Maximum radius of `/claim radius` |
| `inactivity` | Automatic release of inactive lands |
| `visualization` | Particle borders |
| `audit`, `rollback` | What is logged, how long, and rollback limits |
| `admin` | Permission nodes used for administration |
| `update-checker` | Update notifications and automatic updates |
| `blue-map` | BlueMap layer |

### Limits

Players get their limits from permissions; the highest value wins, `unlimited` beats every number:

```
landclaim.limit.lands.<n>        landclaim.limit.lands.unlimited
landclaim.limit.chunks.<n>       landclaim.limit.chunks.unlimited
```

Players without such a permission use `limits.default-lands` and `limits.default-chunks`.

## Integrations

- **PlaceholderAPI** – `%landclaim_lands_owned%`, `%landclaim_chunks_used%`, `%landclaim_lands_limit%`,
  `%landclaim_chunks_limit%`, `%landclaim_chunks_free%`, `%landclaim_bypass%`, `%landclaim_land%`, `%landclaim_land_owner%`,
  `%landclaim_land_role%`, `%landclaim_land_size%`, `%landclaim_land_members%`, `%landclaim_in_land%`, `%landclaim_in_own_land%`,
  `%landclaim_can_build%` and `%landclaim_flag_<flag>%` (for example `%landclaim_flag_pvp%`).
- **BlueMap** – lands are drawn as areas with holes and owner colours in their own layer (`blue-map.enabled`).
- **LuckPerms** – used to read the limits and inactivity exemption of offline players (for example for `/claim transfer`).

## Auto-updater

LandClaim checks GitHub for new releases every few hours and tells administrators (`landclaim.admin.update`) when they join.
`/claim admin update` checks immediately.

With `update-checker.auto-download: true` the new jar is downloaded, verified and installed on the next server restart. The
previous jar is kept in `plugins/LandClaim/update-backups`. Automatic downloads are off by default.

## Commands

`/claim` can also be written `/land` or `/lands`. Almost everything works from the menu as well: `/claim menu`.

### Claiming

| Command | Description |
| --- | --- |
| `/claim` (`/claim claim`) | Claim the chunk you are standing in |
| `/unclaim` (`/claim unclaim`) | Release the chunk (asks for confirmation when the land would split) |
| `/unclaim all` (`/claim unclaim all`) | Release the whole land |
| `/claim auto` | Claim chunks while walking (toggle) |
| `/claim radius <1-10>` | Claim a square around you, up to `bulk-claims.max-radius` (default 3); claims as many chunks as fit |
| `/claim map` (`borders`) | Show the borders with particles (toggle) |
| `/claim confirm`, `/claim cancel` | Confirm or cancel a pending action |
| `/claim list` | Your lands and lands you are a member of |
| `/claim limits` | Your limits and usage |

### Managing lands

| Command | Description |
| --- | --- |
| `/claim menu` (`gui`) | Open the management menu |
| `/claim info` | Information about the land you stand in |
| `/claim select [land]` | Manage a land from anywhere; without a name the selection is cleared |
| `/claim rename <name>` | Rename the land |
| `/claim home [land]`, `/claim sethome` | Teleport to or set the home of a land |
| `/claim visit [player] [land]` | Visit public lands, also of offline players; without arguments opens the visit menu |
| `/claim transfer <player>` | Give the land to another player (asks for confirmation) |
| `/claim flags`, `/claim settings` | Open the flag and settings menus |
| `/claim inspect` | Show the history of a block by clicking it (toggle) |
| `/claim history [page]` | Changes made in the land |

### Members

| Command | Description |
| --- | --- |
| `/claim trust <player> [role]` (`add`) | Add a member; the role is `member` (default) or `manager` |
| `/claim untrust <player>` (`remove`) | Remove a member |
| `/claim members`, `/claim roles` | Open the member and role menus |
| `/claim ban <player>`, `/claim unban <player>` | Ban a player from the land |
| `/claim bans` (`banlist`) | List the banned players |
| `/claim kick <player>` | Send a visitor away |

### Rollback

Requires `landclaim.rollback`; inside your own lands only, anywhere with `landclaim.admin.rollback`.

| Command | Description |
| --- | --- |
| `/claim rollback preview <filter>` | Calculate a rollback, e.g. `p:Steve t:2h r:20 land force` |
| `/claim rollback confirm`, `/claim rollback discard` | Run or drop the preview |
| `/claim rollback jobs` | Show running and finished jobs |
| `/claim rollback undo <job>` | Revert a rollback |
| `/claim rollback cancel <job>` | Stop a running job |

### Administration

| Command | Description |
| --- | --- |
| `/claim admin` | Status of LandClaim |
| `/claim admin bypass` | Toggle the protection bypass for yourself |
| `/claim admin reload` | Reload `config.yml` and the languages |
| `/claim admin unclaim` | Force-release the chunk you stand in |
| `/claim admin delete` | Delete the land you stand in (asks for confirmation) |
| `/claim admin transfer <player>` | Transfer a land ignoring limits |
| `/claim admin limits <player>` | Show the limits and usage of a player |
| `/claim admin inactive [clean]` | List or release inactive lands |
| `/claim admin repair` | Check all lands for split or merge errors |
| `/claim admin update` | Check for updates |

`/claim help [claims|lands|members|history|admin]` shows these lists in the game with clickable commands.

## Permissions

| Permission | Default | Description |
| --- | --- | --- |
| `landclaim.use` | everyone | Use `/claim` and `/unclaim` |
| `landclaim.rollback` | everyone | Roll back changes inside your own lands |
| `landclaim.limit.lands.<n>` / `.unlimited` | – | Number of lands a player may own |
| `landclaim.limit.chunks.<n>` / `.unlimited` | – | Number of chunks a player may own |
| `landclaim.teleport.bypass` | – | No warmup or cooldown for land teleports |
| `landclaim.inactivity.exempt` | – | Lands are never released for inactivity |
| `landclaim.admin` | op | Use the `/claim admin` commands |
| `landclaim.admin.bypass` | op | Allowed to toggle the protection bypass |
| `landclaim.admin.limits` | – | Ignore land and chunk limits |
| `landclaim.admin.manage` | op | Manage members, flags and settings of every land |
| `landclaim.admin.rollback` | op | Roll back and inspect anywhere |
| `landclaim.admin.lockdown` | op | Join while the claims could not be loaded |
| `landclaim.admin.update` | op | Receive update notifications |
| `landclaim.admin.*` | op | All of the `landclaim.admin.*` permissions above |

The names of the `landclaim.admin.*` permissions can be changed in the `admin` section of `config.yml`.

## Building

```
./gradlew build
```

The jar is written to `build/libs`. It needs Java 25.

## License

[PolyForm Noncommercial 1.0.0](LICENSE): you may use and modify LandClaim, but not sell it or use it commercially.
