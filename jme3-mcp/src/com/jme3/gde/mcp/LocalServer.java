package com.jme3.gde.mcp;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import jakarta.servlet.ServletException;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.startup.Tomcat;
import org.apache.catalina.valves.ValveBase;

final class LocalServer implements AutoCloseable {
    static final int PORT = Integer.getInteger("jme.mcp.port",8765);
    private final java.util.Set<byte[]> credentials = new java.util.concurrent.CopyOnWriteArraySet<>();
    private final Tomcat http = new Tomcat();
    private final McpStatelessSyncServer mcp;

    LocalServer(String token, File directory, ToolCatalog.Handler handler) throws Exception {
        if (token != null && !token.matches("[A-Za-z0-9_+/=-]{32,256}")) {
            throw new IllegalArgumentException("JME_MCP_TOKEN must contain 32–256 base64 or base64url characters");
        }
        // NetBeans owns the JVM-wide URL handler factory. This context serves no WARs.
        org.apache.catalina.webresources.TomcatURLStreamHandlerFactory.disable();
        http.setBaseDir(directory.getAbsolutePath());
        http.setPort(token == null ? 0 : PORT);
        var connector = http.getConnector();
        connector.setProperty("address", "127.0.0.1");
        connector.setThrowOnFailure(true);
        var context = http.addContext("", directory.getAbsolutePath());
        context.setParentClassLoader(getClass().getClassLoader());
        if (token != null) authorize(token);
        context.getPipeline().addValve(new ValveBase(true) {
            @Override public void invoke(Request req, Response res) throws IOException, ServletException {
                String origin = req.getHeader("Origin");
                String host = "127.0.0.1:" + port();
                if (!host.equals(req.getHeader("Host")) || (origin != null && !("http://" + host).equals(origin))) {
                    res.sendError(403);
                    return;
                }
                String auth = req.getHeader("Authorization");
                byte[] supplied = auth == null ? new byte[0] : auth.getBytes(StandardCharsets.UTF_8);
                if (credentials.stream().noneMatch(key -> MessageDigest.isEqual(key, supplied))) {
                    res.setHeader("WWW-Authenticate", "Bearer");
                    res.sendError(401);
                    return;
                }
                getNext().invoke(req, res);
            }
        });
        var transport = HttpServletStatelessServerTransport.builder().messageEndpoint("/mcp")
                // store_material_texture accepts PNGs up to 12 MiB, i.e. 16 MiB of base64 plus the JSON-RPC envelope.
                .maxRequestSize(17 * 1024 * 1024).build();
        var builder = McpServer.sync(transport).serverInfo("jme3-mcp", version());
        new ToolCatalog().register(builder, handler);
        mcp = builder.build();
        try {
            var servlet = Tomcat.addServlet(context, "mcp", transport);
            servlet.setAsyncSupported(true);
            context.addServletMappingDecoded("/mcp", "mcp", false);
            http.start();
        } catch (Exception ex) {
            close();
            throw ex;
        }
    }

    int port() { return http.getConnector().getLocalPort(); }

    Runnable authorize(String token) {
        byte[] key = ("Bearer " + token).getBytes(StandardCharsets.US_ASCII);
        credentials.add(key);
        return () -> credentials.remove(key);
    }

    @Override public void close() {
        try {
            mcp.closeGracefully();
        } finally {
            try {
                // Reactor is private to this module. Release its worker pools on unload.
                reactor.core.scheduler.Schedulers.shutdownNow();
                http.stop();
                http.destroy();
            } catch (Exception ex) {
                Logger.getLogger(getClass().getName()).log(Level.WARNING, "MCP shutdown failed", ex);
            }
        }
    }

    // Same revision as the launcher and the distribution ZIP: OpenIDE-Module-Implementation-Version.
    static String version() {
        var module = org.openide.modules.Modules.getDefault().ownerOf(LocalServer.class);
        return module == null || module.getImplementationVersion() == null ? "dev" : "r" + module.getImplementationVersion();
    }
}
