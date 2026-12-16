# Changelog

## 1.0.6
- Updated to Qavlen 0.6.3.
- The build uses the Qavlen Gradle plugin for the dependency versions, command processing and shading.
- Adventure is no longer bundled; Paper provides it. The jar is smaller.

## 1.0.5

### Commands
- `/claim unclaim` and `/claim unclaim all` work like `/unclaim` and `/unclaim all`, and `/claim claim` works like `/claim`.
- New aliases: `/claim help` → `h`, `/claim map` → `borders`, `/claim menu` → `gui`, `/claim trust` → `add`, `/claim untrust` → `remove`,
  `/claim bans` → `banlist`. All existing commands and aliases keep working.
- The help pages now list every command, including `confirm`, `cancel`, the rollback subcommands and all admin subcommands.

### Fixes
- `/claim info` no longer shows the internal land id to everyone; administrators still see it.
- The rollback help described the job number of `undo` and `cancel` as optional although it is required.
- `landclaim.inactivity.exempt` and `landclaim.teleport.bypass` are declared in `plugin.yml`, so permission plugins list them.

### Documentation
- New `README.md` with features, installation, configuration, databases, integrations, auto-updater, commands and permissions.

## 1.0.4
- Qavlen 0.5.9 and optional automatic updates (`update-checker.auto-download`, off by default).
- Particle borders cache their outline and limit the particles per tick.

## 1.0.3
- Menus: closing no longer reopens them, renaming asks in chat without reopening the menu.

## 1.0.2
- BlueMap integration, PolyForm Noncommercial license, ktlint.

## 1.0.1
- Lockdown mode only lets administrators join and build when claims could not be loaded.

## 1.0.0
- First release.
