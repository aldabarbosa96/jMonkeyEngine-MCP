package com.jme3.gde.mcp;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.netbeans.spi.sendopts.*;
import org.openide.util.lookup.ServiceProvider;
import org.openide.windows.WindowManager;

/** NetBeans forwards the option to the SDK that owns the selected user directory. */
@ServiceProvider(service = OptionProcessor.class)
public final class BridgeOption extends OptionProcessor {
    private static final Option CONNECT = Option.requiredArgument(Option.NO_SHORT_NAME, "jme-mcp-connect");

    @Override protected Set<Option> getOptions() { return Set.of(CONNECT); }

    @Override protected void process(Env env, Map<Option,String[]> values) {
        String[] parts = values.get(CONNECT)[0].split(":", 2);
        if (parts.length != 2 || !parts[0].matches("[0-9]{1,5}"))
            throw new IllegalArgumentException("Invalid launcher rendezvous");
        int port = Integer.parseInt(parts[0]);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid launcher port");
        UUID id = UUID.fromString(parts[1]);
        WindowManager.getDefault().invokeWhenUIReady(() -> Thread.startVirtualThread(() -> connect(port, id)));
    }

    private static void connect(int port, UUID id) {
        Path file = Path.of(System.getProperty("java.io.tmpdir"), "jme-bridge-" + id);
        try (Socket socket = new Socket()) {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) != 64) return;
            String secret = Files.readString(file);
            if (!secret.matches("[a-f0-9]{64}")) return;
            socket.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            socket.setSoTimeout(10000);
            var out = new DataOutputStream(socket.getOutputStream());
            var in = new DataInputStream(socket.getInputStream());
            out.writeUTF(secret.substring(0,32));
            if (!in.readUTF().equals(secret.substring(32))) return;
            String token = in.readUTF();
            if (!token.matches("[a-f0-9]{64}")) return;
            LocalServer server = Installer.forLauncher();
            Runnable revoke = server.authorize(token);
            try {
                out.writeInt(server.port());
                out.writeLong(ProcessHandle.current().pid());
                socket.setSoTimeout(0);
                in.read(); // EOF revokes this client's credential, even after an abrupt exit.
            } finally { revoke.run(); }
        } catch (Exception ex) {
            java.util.logging.Logger.getLogger(BridgeOption.class.getName()).fine(ex.toString());
        }
    }
}
