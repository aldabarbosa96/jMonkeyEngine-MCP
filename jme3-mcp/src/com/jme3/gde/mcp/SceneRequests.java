package com.jme3.gde.mcp;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** A bounded retry window scoped to one server process. Only accepting a new UUID can run a write. */
final class SceneRequests {
    private static final long WINDOW_MS = 600_000;
    private static final ThreadLocal<Entry> ACTIVE = new ThreadLocal<>();
    private final Map<UUID, Entry> entries = new HashMap<>();

    private static final class Entry {
        final String tool;
        final Map<String,Object> arguments;
        final long expires;
        final CompletableFuture<CallToolResult> reply = new CompletableFuture<>();
        volatile String state;
        Entry(String tool, Map<String,Object> arguments, long expires) {
            this.tool = tool;
            // Map.copyOf rejects null values, and null is a valid argument (e.g. clearing a texture).
            this.arguments = Collections.unmodifiableMap(new HashMap<>(arguments));
            this.expires = expires;
            boolean preparing = tool.equals("bake_light_probe") ||
                    tool.equals("process_scene") && "apply".equals(arguments.get("phase"));
            state = preparing ? "preparing" : "running";
        }
    }

    private static UUID key(Map<String,Object> args) {
        return UUID.fromString(SceneTools.string(args,"requestId"));
    }

    CallToolResult execute(String tool, Map<String,Object> args, Supplier<CallToolResult> action) {
        UUID id = key(args);
        long now = System.currentTimeMillis();
        if (!(args.get("expiresAt") instanceof Number n) || n.doubleValue()!=n.longValue()
                || n.longValue()<=now || n.longValue()>now+WINDOW_MS)
            throw new IllegalArgumentException("expiresAt must be a future Unix timestamp in milliseconds within ten minutes");
        Entry entry;
        boolean owner;
        synchronized(this) {
            entries.values().removeIf(e -> e.expires<=now && e.reply.isDone());
            entry=entries.get(id);
            owner=entry==null;
            if(owner) {
                if(entries.size()>=256) throw new IllegalStateException("Retry window full. Wait for older requests to expire");
                entry=new Entry(tool,args,n.longValue());
                entries.put(id,entry);
            } else if(!entry.tool.equals(tool) || !entry.arguments.equals(args)) {
                throw new IllegalArgumentException("requestId already belongs to different arguments");
            }
        }
        if(owner) {
            ACTIVE.set(entry);
            try {
                var response=action.get();
                synchronized(entry) {
                    if(!entry.state.equals("cancelled")) entry.state=Boolean.TRUE.equals(response.isError()) ? "failed" : "completed";
                    entry.reply.complete(response);
                }
            } catch(RuntimeException | Error failure) {
                entry.state="failed";
                entry.reply.completeExceptionally(failure);
                throw failure;
            } finally { ACTIVE.remove(); }
        }
        return entry.reply.join();
    }

    /** Called on the request worker before dispatching a prepared edit to the EDT. */
    static void checkCancelled() {
        var entry=ACTIVE.get();
        if(entry!=null && entry.state.equals("cancelled")) throw new CancellationException("Request cancelled before commit");
    }

    static void commit() {
        var entry=ACTIVE.get();
        if(entry==null) return;
        synchronized(entry) {
            if(entry.state.equals("cancelled")) throw new CancellationException("Request cancelled before commit");
            entry.state="committing";
        }
    }

    synchronized Object status(Map<String,Object> args, boolean cancel) {
        var entry=entries.get(key(args));
        if(entry==null || entry.expires<=System.currentTimeMillis() && entry.reply.isDone())
            throw new IllegalArgumentException("Unknown or expired requestId in this SDK session");
        synchronized(entry) {
            if(cancel && entry.state.equals("preparing")) entry.state="cancelled";
            return Map.of("tool",entry.tool,"state",entry.state,"expiresAt",entry.expires);
        }
    }
}
