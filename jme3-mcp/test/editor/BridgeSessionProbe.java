package com.jme3.launcher;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;

/** Verify the HTTP credentials of two clients attached to the smoke test's isolated SDK. */
public final class BridgeSessionProbe {
    private static final HttpClient HTTP = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();

    private static int status(SdkConnection.Session session, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + session.port() + "/mcp"))
                .timeout(Duration.ofSeconds(10)).header("Content-Type","application/json")
                .header("Accept","application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"));
        if (token != null) request.header("Authorization","Bearer " + token);
        return HTTP.send(request.build(),HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    public static void main(String[] args) throws Exception {
        var first = SdkConnection.connect();
        try (var firstControl = first.control()) {
            var second = SdkConnection.connect();
            try (var secondControl = second.control()) {
                if (first.pid() != Long.parseLong(args[0]) || first.pid() != second.pid()
                        || first.port() != second.port() || first.token().equals(second.token()))
                    throw new AssertionError("Expected distinct credentials attached to the same SDK");
                if (status(first,null) != 401 || status(first,first.token()) != 200)
                    throw new AssertionError("Authentication failed");
                firstControl.close();
                long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                while (status(first,first.token()) != 401) {
                    if (System.nanoTime() >= deadline) throw new AssertionError("Credential did not expire");
                    Thread.sleep(25);
                }
                if (status(second,second.token()) != 200) throw new AssertionError("Other client lost access");
            }
        }
    }
}
