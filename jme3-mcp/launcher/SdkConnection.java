package com.jme3.launcher;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;

final class SdkConnection {
    private static final SecureRandom RANDOM = new SecureRandom();

    record Session(Socket control, int port, long pid, String token) {
        @Override public String toString() { return "SDK on port " + port; }
    }

    private static String randomKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static List<String> command() throws Exception {
        var command = new ArrayList<String>();
        String installed = System.getenv("JME_SDK_EXECUTABLE");
        String profile = System.getenv("JME_SDK_USERDIR");
        if (installed != null && !installed.isBlank()) {
            command.add(installed);
        } else {
            Path root = Path.of(SdkConnection.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
            while (root != null && !Files.exists(root.resolve("build/cluster/modules/com-jme3-gde-mcp.jar"))) root = root.getParent();
            if (root == null) throw new IOException("Set JME_SDK_EXECUTABLE to the installed SDK executable");
            boolean windows = File.separatorChar == '\\';
            command.add(root.resolve("netbeans/platform/lib/" + (windows ? "nbexec64.exe" : "nbexec")).toString());
            Collections.addAll(command, "--jdkhome", System.getProperty("java.home"), "--branding", "jmonkeyplatform");
            var clusters = new StringJoiner(File.pathSeparator);
            clusters.add(root.resolve("build/cluster").toString());
            for (String name : List.of("extide","groovy","harness","ide","java","nb","platform"))
                clusters.add(root.resolve("netbeans").resolve(name).toString());
            Collections.addAll(command, "--clusters", clusters.toString());
            var properties = new Properties();
            try (var in = Files.newInputStream(root.resolve("nbproject/project.properties"))) { properties.load(in); }
            Collections.addAll(command, properties.getProperty("run.args.extra").trim().split("\\s+"));
            if (profile == null) profile = root.resolve("build/testuserdir").toString();
        }
        if (profile != null) Collections.addAll(command, "--userdir", profile);
        return command;
    }

    private static FileAttribute<?> privateAccess(Path directory) throws IOException {
        if (Files.getFileStore(directory).supportsFileAttributeView("posix"))
            return PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
        var owner = FileSystems.getDefault().getUserPrincipalLookupService()
                .lookupPrincipalByName(System.getProperty("user.name"));
        var acl = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class)).build();
        return new FileAttribute<List<AclEntry>>() {
            public String name() { return "acl:acl"; }
            public List<AclEntry> value() { return List.of(acl); }
        };
    }

    static Session connect() throws Exception {
        var command = command();
        var directory = Path.of(System.getProperty("java.io.tmpdir"));
        var id = UUID.randomUUID();
        var file = Files.createFile(directory.resolve("jme-bridge-" + id), privateAccess(directory));
        try (var listener = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            var proof = randomKey();
            Files.writeString(file, proof);
            Collections.addAll(command, "--jme-mcp-connect", listener.getLocalPort() + ":" + id);
            var child = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            child.getOutputStream().close();
            listener.setSoTimeout(500);
            long deadline = System.nanoTime() + Duration.ofSeconds(110).toNanos();
            while (System.nanoTime() < deadline) {
                if (!child.isAlive()) {
                    int code = child.exitValue();
                    if (code != 0 && code != -252 && code != 4) throw new IOException("SDK launcher exited with code " + code);
                }
                Socket socket;
                try { socket = listener.accept(); } catch (SocketTimeoutException ex) { continue; }
                boolean accepted = false;
                try {
                    socket.setSoTimeout(15000);
                    var in = new DataInputStream(socket.getInputStream());
                    if (!in.readUTF().equals(proof.substring(0,32))) continue;
                    var out = new DataOutputStream(socket.getOutputStream());
                    String token = randomKey();
                    out.writeUTF(proof.substring(32));
                    out.writeUTF(token);
                    int port = in.readInt();
                    long pid = in.readLong();
                    socket.setSoTimeout(0);
                    accepted = true;
                    return new Session(socket, port, pid, token);
                } finally { if (!accepted) socket.close(); }
            }
            throw new IOException("SDK did not connect. Check the installed plugin, profile and first-run dialogs.");
        } finally { Files.deleteIfExists(file); }
    }
}
