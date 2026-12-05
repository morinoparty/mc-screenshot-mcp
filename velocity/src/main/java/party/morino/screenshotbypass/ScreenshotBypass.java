package party.morino.screenshotbypass;

import com.google.inject.Inject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import java.io.IOException;
import java.io.Reader;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

/** Lets configured bot accounts skip Mojang authentication, but only from configured IP addresses. */
public final class ScreenshotBypass {
    private final Logger logger;
    private final Path file;
    private volatile Set<String> usernames = Set.of();
    private volatile Set<InetAddress> addresses = Set.of();

    @Inject
    public ScreenshotBypass(ProxyServer proxy, Logger logger, @DataDirectory Path dataDirectory) throws IOException {
        this.logger = logger;
        this.file = dataDirectory.resolve("config.properties");
        if (Files.notExists(file)) {
            Files.createDirectories(dataDirectory);
            Files.writeString(file, """
                # Offline login is allowed only when BOTH the username and the remote IP match.
                # Comma separated. Apply edits with /screenshotbypass reload. Example:
                # usernames=ScreenshotBot
                # addresses=203.0.113.10
                usernames=
                addresses=
                """);
        }
        // load and register here rather than on ProxyInitializeEvent, which a plugin loaded later (PlugMan) never sees
        load();
        proxy.getCommandManager().register(proxy.getCommandManager().metaBuilder("screenshotbypass").plugin(this).build(),
            new ReloadCommand());
    }

    private void load() throws IOException {
        Properties props = new Properties();
        try (Reader r = Files.newBufferedReader(file)) {
            props.load(r);
        }
        // literal IPs only: getByName on a hostname would trust DNS
        Set<InetAddress> ips = split(props.getProperty("addresses", "")).stream()
            .map(ScreenshotBypass::parseIpLiteral).collect(Collectors.toUnmodifiableSet());
        usernames = split(props.getProperty("usernames", ""));
        addresses = ips;
        logger.info("offline bypass for {} from {}", usernames, addresses);
    }

    @Subscribe
    public void onPreLogin(PreLoginEvent event) {
        if (!event.getResult().isAllowed()) return;
        String username = event.getUsername();
        InetAddress remote = event.getConnection().getRemoteAddress().getAddress();
        if (shouldBypass(usernames, addresses, username, remote)) {
            logger.info("offline bypass: {} from {}", username, remote.getHostAddress());
            event.setResult(PreLoginEvent.PreLoginComponentResult.forceOfflineMode());
        } else if (usernames.contains(username)) {
            logger.warn("no offline bypass for {}: remote {} is not in addresses {}", username, remote.getHostAddress(), addresses);
        }
    }

    static boolean shouldBypass(Set<String> usernames, Set<InetAddress> addresses, String username, InetAddress remote) {
        return usernames.contains(username) && addresses.contains(remote);
    }

    static InetAddress parseIpLiteral(String ip) {
        if (!ip.matches("[0-9.]+|[0-9a-fA-F:]+")) throw new IllegalArgumentException("not an IP literal: " + ip);
        try {
            return InetAddress.getByName(ip);
        } catch (IOException e) {
            throw new IllegalArgumentException("not an IP literal: " + ip, e);
        }
    }

    private static Set<String> split(String csv) {
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    /** /screenshotbypass reload (permission screenshotbypass.reload). A bad file keeps the previous lists. */
    private final class ReloadCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            if (invocation.arguments().length != 1 || !invocation.arguments()[0].equals("reload")) {
                invocation.source().sendMessage(Component.text("usage: /screenshotbypass reload"));
                return;
            }
            try {
                load();
                invocation.source().sendMessage(Component.text("reloaded: " + usernames + " from " + addresses));
            } catch (IOException | RuntimeException e) {
                invocation.source().sendMessage(Component.text("reload failed, keeping the previous config: " + e.getMessage()));
            }
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            return invocation.arguments().length <= 1 ? List.of("reload") : List.of();
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
            return invocation.source().hasPermission("screenshotbypass.reload");
        }
    }
}
