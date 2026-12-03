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
    private static final String HOST = "127.0.0.1:" + PORT;
    private final Tomcat http = new Tomcat();
    private final McpStatelessSyncServer mcp;

    LocalServer(String token, File directory, ToolCatalog.Handler handler) throws Exception {
        if (!token.matches("[A-Za-z0-9_+/=-]{32,256}")) {
            throw new IllegalArgumentException("JME_MCP_TOKEN must contain 32–256 base64 or base64url characters");
        }
        // NetBeans owns the JVM-wide URL handler factory. This context serves no WARs.
        org.apache.catalina.webresources.TomcatURLStreamHandlerFactory.disable();
        http.setBaseDir(directory.getAbsolutePath());
        http.setPort(PORT);
        var connector = http.getConnector();
        connector.setProperty("address", "127.0.0.1");
        connector.setThrowOnFailure(true);
        var context = http.addContext("", directory.getAbsolutePath());
        context.setParentClassLoader(getClass().getClassLoader());
        byte[] expected = ("Bearer " + token).getBytes(StandardCharsets.US_ASCII);
        context.getPipeline().addValve(new ValveBase(true) {
            @Override public void invoke(Request req, Response res) throws IOException, ServletException {
                String origin = req.getHeader("Origin");
                if (!HOST.equals(req.getHeader("Host")) || (origin != null && !("http://" + HOST).equals(origin))) {
                    res.sendError(403);
                    return;
                }
                String auth = req.getHeader("Authorization");
                if (auth == null || !MessageDigest.isEqual(expected, auth.getBytes(StandardCharsets.UTF_8))) {
                    res.setHeader("WWW-Authenticate", "Bearer");
                    res.sendError(401);
                    return;
                }
                getNext().invoke(req, res);
            }
        });
        var transport = HttpServletStatelessServerTransport.builder().messageEndpoint("/mcp")
                .maxRequestSize(64 * 1024).build();
        var builder = McpServer.sync(transport).serverInfo("jme3-mcp", "0.3.0");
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
}
