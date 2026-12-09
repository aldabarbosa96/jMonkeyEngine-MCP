package com.jme3.gde.mcp;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import org.netbeans.spi.sendopts.*;
import org.openide.util.RequestProcessor;
import org.openide.util.lookup.ServiceProvider;
import org.openide.windows.WindowManager;

/** NetBeans forwards this option to the instance owning the selected user directory. */
@ServiceProvider(service = OptionProcessor.class)
public final class LaunchSceneOption extends OptionProcessor {
    private static final Option OPEN = Option.requiredArgument(Option.NO_SHORT_NAME, "jme-mcp-open");
    private static final RequestProcessor QUEUE = new RequestProcessor("MCP scene launcher", 1);
    private static final SceneTools SCENES = new SceneTools();

    @Override protected Set<Option> getOptions() { return Set.of(OPEN); }

    @Override protected void process(Env env, Map<Option,String[]> values) {
        String[] parts = values.get(OPEN)[0].split("-", 2);
        if (parts.length != 2 || !parts[0].matches("[0-9]{1,5}") || !parts[1].matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("Invalid launcher rendezvous");
        int port = Integer.parseInt(parts[0]);
        WindowManager.getDefault().invokeWhenUIReady(() -> QUEUE.post(() -> serve(port, parts[1])));
    }

    private static void serve(int port, String challenge) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            socket.setSoTimeout(5000);
            var output = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8);
            output.println("JME-MCP " + challenge.substring(0, 32));
            var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String encoded = input.readLine();
            if (encoded == null || !encoded.startsWith(challenge.substring(32) + " ")) return;
            try {
                var scene = Path.of(new String(Base64.getDecoder().decode(encoded.substring(33)), StandardCharsets.UTF_8));
                SCENES.call("open_scene", ProjectDocuments.resolve("open_scene", Map.of("path", scene.toString())));
                output.println("OK " + ProcessHandle.current().pid());
            } catch (Exception ex) {
                String message = Objects.toString(ex.getMessage(), ex.getClass().getSimpleName());
                output.println("ERROR " + Base64.getEncoder().encodeToString(message.getBytes(StandardCharsets.UTF_8)));
            }
        } catch (IOException ex) {
            java.util.logging.Logger.getLogger(LaunchSceneOption.class.getName()).fine(ex.toString());
        }
    }

}
