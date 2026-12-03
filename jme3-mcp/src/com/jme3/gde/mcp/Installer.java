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
        if (token == null || token.isBlank()) return;
        enabled = true;
        RequestProcessor.getDefault().post(() -> start(token));
    }

    private static synchronized void start(String token) {
        if (!enabled || server!=null) return;
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(Installer.class.getClassLoader());
            server = new LocalServer(token, Places.getCacheSubdirectory("jme3-mcp"), new SceneTools());
        } catch (Exception ex) {
            for(Throwable cause=ex;cause!=null;cause=cause.getCause()) {
                if(cause instanceof java.net.BindException) {
                    Logger.getLogger(Installer.class.getName()).warning("MCP loopback port "+LocalServer.PORT+" is occupied. Retrying in five seconds");
                    retry=RequestProcessor.getDefault().post(()->start(token),5000);
                    return;
                }
            }
            Logger.getLogger(Installer.class.getName()).log(Level.SEVERE, "MCP startup failed", ex);
        } finally {
            thread.setContextClassLoader(previous);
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
