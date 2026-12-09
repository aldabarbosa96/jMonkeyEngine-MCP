package com.jme3.gde.mcp;

import java.util.logging.Level;
import java.util.logging.Logger;
import org.openide.modules.ModuleInstall;
import org.openide.modules.Places;
import org.openide.util.RequestProcessor;

public final class Installer extends ModuleInstall {
    // NetBeans can recreate ModuleInstall callbacks. Keep the listener for the module classloader's lifetime.
    private static LocalServer server;
    private static boolean enabled;
    private static RequestProcessor.Task retry;

    @Override public void restored() { enable(); }

    private static synchronized void enable() {
        String token = System.getenv("JME_MCP_TOKEN");
        enabled = true;
        if (token != null && !token.isBlank()) RequestProcessor.getDefault().post(() -> start(token));
    }

    static synchronized LocalServer forLauncher() throws Exception {
        if (!enabled) throw new IllegalStateException("MCP module is disabled");
        if (server == null) {
            String configured = System.getenv("JME_MCP_TOKEN");
            server = create(configured == null || configured.isBlank() ? null : configured);
        }
        return server;
    }

    private static LocalServer create(String token) throws Exception {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(Installer.class.getClassLoader());
            return new LocalServer(token, Places.getCacheSubdirectory("jme3-mcp"), new SceneTools());
        } finally { thread.setContextClassLoader(previous); }
    }

    private static synchronized void start(String token) {
        if (!enabled || server!=null) return;
        try {
            server = create(token);
        } catch (Exception ex) {
            for(Throwable cause=ex;cause!=null;cause=cause.getCause()) {
                if(cause instanceof java.net.BindException) {
                    Logger.getLogger(Installer.class.getName()).warning("MCP loopback port "+LocalServer.PORT+" is occupied. Retrying in five seconds");
                    retry=RequestProcessor.getDefault().post(()->start(token),5000);
                    return;
                }
            }
            Logger.getLogger(Installer.class.getName()).log(Level.SEVERE, "MCP startup failed", ex);
        }
    }

    @Override public void close() { stop(); }

    private static synchronized void stop() {
        enabled = false;
        if(retry!=null) retry.cancel();
        if (server != null) {
            server.close();
            server = null;
        }
    }

    @Override public void uninstalled() {
        close();
    }
}
