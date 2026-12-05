# mc-screenshot-mcp

Take Minecraft screenshots rendered with Fabric + Iris + Complementary Reimagined (Euphoria Patches) through MCP.
The client joins a running Velocity network as a bot, teleports with `/tp`, and captures the frame.

Documentation (Japanese): https://morinoparty.github.io/mc-screenshot-mcp/

- `fabric/` — client mod that serves MCP (Streamable HTTP) on `127.0.0.1:25580/mcp`
- `velocity/` — Velocity plugin that lets the bot log in offline only when both its name and IP match
- `client/` — launcher: pinned Modrinth manifest, shader presets, `run.sh` (portablemc + headless gamescope)
- `docs/` — documentation site (`pnpm install && pnpm dev`)

```bash
./gradlew build
client/run.sh <velocity-host> [port]
claude mcp add --transport http mc-screenshot http://127.0.0.1:25580/mcp
```

See `docs/content/docs/` for setup, the Velocity bypass, and shader presets.
