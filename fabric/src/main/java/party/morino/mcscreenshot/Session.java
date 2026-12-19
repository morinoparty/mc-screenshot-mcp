package party.morino.mcscreenshot;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

/**
 * Joins the server only while tools need it: connects on demand, switches backends with /server,
 * and leaves after an idle period so the bot does not sit on the server.
 * All methods are called from the single MCP thread.
 */
final class Session {
    private static final Minecraft MC = Minecraft.getInstance();
    private static final String ADDRESS = System.getProperty("mcscreenshot.server", "");
    private static final long IDLE_MS = Long.getLong("mcscreenshot.idleSeconds", 300) * 1000;
    private static final ScheduledExecutorService TIMER =
        Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "mc-screenshot-mcp-idle"));
    private static ScheduledFuture<?> idle;
    // backend chosen with /server since joining; null = the proxy's default
    private static String backend;

    private Session() {}

    /** Stop the idle timer while a tool runs. */
    static synchronized void begin() {
        if (idle != null) idle.cancel(false);
    }

    /** Leave the server after IDLE_MS without tool calls. */
    static synchronized void end() {
        if (IDLE_MS <= 0) return;
        idle = TIMER.schedule(() -> MC.execute(() -> {
            if (MC.level != null) {
                ScreenshotMcp.LOG.info("idle for {}s, leaving the server", IDLE_MS / 1000);
                // same path as the pause menu's Disconnect button; Minecraft.disconnect alone keeps the socket open
                MC.disconnectFromWorld(Component.literal("idle"));
            }
        }), IDLE_MS, TimeUnit.MILLISECONDS);
    }

    /** Connected to a world, optionally on the given backend. Returns a note for the tool result, or "". */
    static String ensure(String server) throws Exception {
        String note = "";
        if (!call(() -> MC.player != null && MC.level != null)) {
            if (ADDRESS.isEmpty()) throw new IllegalStateException("not connected and no server configured (MCSS_SERVER_HOST)");
            call(() -> {
                ServerData data = new ServerData("mcp", ADDRESS, ServerData.Type.OTHER);
                // accept server resource packs without the Yes/No prompt, so shots look like what players see
                data.setResourcePackStatus(ServerData.ServerPackStatus.ENABLED);
                ConnectScreen.startConnecting(new TitleScreen(), MC, ServerAddress.parseString(ADDRESS), data, false, null);
                return true;
            });
            waitFor(() -> MC.player != null && MC.level != null && MC.gui.screen() == null && MC.gui.overlay() == null, 120_000, "joining " + ADDRESS);
            backend = null;
            spectate();
            note = "joined " + ADDRESS + "\n";
        }
        if (server != null && !server.matches("[A-Za-z0-9_.-]+")) throw new IllegalArgumentException("invalid server name: " + server);
        if (server != null && !server.equals(backend)) {
            ClientLevel before = MC.submit(() -> MC.level).get(60, TimeUnit.SECONDS);
            call(() -> {
                MC.player.connection.sendCommand("server " + server);
                return true;
            });
            // shortcut: right after joining we don't know which backend the proxy picked; when /server targets the one
            // we are on, the level never changes, so a switch that hasn't started within 5s counts as "already there".
            boolean started = poll(() -> MC.level != before, 5_000);
            if (started) waitFor(() -> MC.player != null && MC.level != null && MC.level != before && MC.gui.screen() == null && MC.gui.overlay() == null,
                120_000, "switching to " + server);
            backend = server;
            if (started) spectate();
            note += (started ? "switched to " : "already on ") + server + "\n";
        }
        return note;
    }

    /** No falling and no own shadow in the shot. Needs minecraft.command.gamemode on each backend; namespaced to skip EssentialsX. */
    private static void spectate() throws Exception {
        call(() -> {
            MC.player.connection.sendCommand("minecraft:gamemode spectator");
            return true;
        });
    }

    private static boolean call(BooleanSupplier task) throws Exception {
        return MC.submit(task::getAsBoolean).get(60, TimeUnit.SECONDS);
    }

    private static boolean poll(BooleanSupplier cond, long ms) throws Exception {
        long deadline = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < deadline) {
            if (call(cond)) return true;
            Thread.sleep(250);
        }
        return false;
    }

    private static void waitFor(BooleanSupplier cond, long ms, String what) throws Exception {
        long deadline = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < deadline) {
            if (call(cond)) return;
            String reason = MC.submit(() -> MC.gui.screen() instanceof DisconnectedScreen d ? d.getNarrationMessage().getString() : null)
                .get(60, TimeUnit.SECONDS);
            if (reason != null) {
                call(() -> {
                    MC.setScreenAndShow(new TitleScreen());
                    return true;
                });
                throw new IllegalStateException("disconnected while " + what + ": " + reason);
            }
            Thread.sleep(250);
        }
        String state = MC.submit(() -> "screen " + MC.gui.screen() + ", overlay " + MC.gui.overlay()).get(60, TimeUnit.SECONDS);
        throw new IllegalStateException("timed out " + what + " (" + state + ")");
    }
}
