package com.jme3.launcher;

import io.modelcontextprotocol.client.*;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema.*;
import java.io.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CountDownLatch;

public final class Launcher {
    private SdkConnection.Session session;
    private McpSyncClient client;
    private static final Duration TIMEOUT = Duration.ofSeconds(120);

    private synchronized McpSyncClient backend() throws Exception {
        if (client != null && ProcessHandle.of(session.pid()).map(ProcessHandle::isAlive).orElse(false)) return client;
        disconnect();
        var connected = SdkConnection.connect();
        session = connected;
        try {
            var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + session.port())
                    .clientBuilder(HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY))
                    .endpoint("/mcp").openConnectionOnStartup(false).resumableStreams(false)
                    .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + session.token()))
                    .maxResponseSize(32 * 1024 * 1024).build();
            client = McpClient.sync(transport).requestTimeout(TIMEOUT).build();
            client.initialize();
            Thread.startVirtualThread(() -> {
                try { connected.control().getInputStream().read(); } catch (IOException ignored) {}
                synchronized (this) { if (session == connected) disconnect(); }
            });
            return client;
        } catch (Exception ex) { disconnect(); throw ex; }
    }

    private synchronized void disconnect() {
        if (session != null) {
            try { session.control().close(); } catch (IOException ignored) {}
            session = null;
        }
        if (client != null) { client.close(); client = null; }
    }

    private CallToolResult call(CallToolRequest request) {
        McpSyncClient target = null;
        try {
            // Do not replay a mutation on connection failure. Its result may already be committed.
            target = backend();
            return target.callTool(request);
        } catch (Exception ex) {
            synchronized (this) { if (target != null && target == client) disconnect(); }
            return CallToolResult.builder().isError(true)
                    .addTextContent("SDK request failed: " + Objects.toString(ex.getMessage(), ex.getClass().getSimpleName())).build();
        }
    }

    public static void main(String[] args) throws Exception {
        var bridge = new Launcher();
        var mapper = McpJsonDefaults.getMapper();
        var eof = new CountDownLatch(1);
        var input = new FilterInputStream(System.in) {
            @Override public int read(byte[] b, int off, int len) throws IOException {
                int count = super.read(b, off, len);
                if (count < 0) eof.countDown();
                return count;
            }
        };
        var stdio = new StdioServerTransportProvider(mapper, input, System.out, 32 * 1024 * 1024);
        var spec = McpServer.sync(stdio).serverInfo("jme3-mcp", version()).requestTimeout(TIMEOUT);
        try (var stream = Launcher.class.getResourceAsStream("/tools.json")) {
            for (var tool : mapper.readValue(stream.readAllBytes(), Tool[].class)) {
                spec.toolCall(tool, (exchange, request) -> bridge.call(request));
            }
        }
        var server = spec.build();
        eof.await();
        bridge.disconnect();
        server.close();
    }

    // Implementation-Version is set by the mcpLauncher task from the module manifest.
    static String version() {
        String revision = Launcher.class.getPackage().getImplementationVersion();
        return revision == null ? "dev" : "r" + revision;
    }
}
