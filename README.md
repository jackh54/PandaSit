# PandaSit

Right-click a stair with an empty hand to sit on it. Sneak to stand up.

Runs on Paper, Purpur and Folia, Minecraft 1.21 and newer. Java 21. No commands, no dependencies.

Docs: https://docs.pandascript.dev/pandasit/

## How it works

- Only the bottom half of a stair works, and only when there's room above it.
- Sneak-clicking or clicking with an item in your hand does nothing, so you can still build against stairs.
- One player per stair. Breaking the stair, teleporting, dying or logging out stands the player up.
- Respects protection plugins: if a claim or region blocks using the stair, you can't sit on it.
- The seat is an invisible marker armor stand that is never saved to the world, so a crash can't leave seats behind.

## Configuration

`plugins/PandaSit/config.yml`:

```yaml
allowed-stairs:        # every stair in 1.21.11 by default
  - OAK_STAIRS
  # ...
require-permission: false
sit-permission: pandasit.use
```

## Building

```bash
mvn package
```

The jar is written to `target/PandaSit-<version>.jar`.
