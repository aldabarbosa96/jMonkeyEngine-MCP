package com.jme3.gde.mcp;

import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.asset.TextureKey;
import com.jme3.texture.Texture;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.openide.filesystems.FileUtil;

/** Exclusive creation of a group of new project assets; never replace an existing asset. */
final class ProcessingAssets {
    private final Path root;
    private final Map<String,byte[]> files=new LinkedHashMap<>();
    private boolean published;

    ProcessingAssets(ProjectAssetManager manager) throws IOException {
        root=FileUtil.toFile(manager.getAssetFolder()).toPath().toRealPath();
    }

    private Path resolve(String asset) throws IOException {
        if(asset==null || asset.indexOf('\\')>=0 || asset.indexOf(':')>=0 || Arrays.stream(asset.split("/",-1))
                .anyMatch(part->part.isBlank() || part.equals(".") || part.equals("..")))
            throw new IllegalArgumentException("Expected a relative project asset path: "+asset);
        Path path=root.resolve(asset).normalize();
        for(Path p=path;p!=null && !p.equals(root);p=p.getParent())
            if(Files.isSymbolicLink(p) || Files.exists(p) && !p.toRealPath().startsWith(root))
                throw new IOException("Asset path escapes the project: "+asset);
        return path;
    }
    byte[] read(String asset) throws IOException { return Files.readAllBytes(resolve(asset)); }
    Texture texture(ProjectAssetManager manager,String asset,boolean flip) throws IOException {
        if(!Files.isRegularFile(resolve(asset))) throw new IOException("Missing project texture: "+asset);
        return manager.loadTexture(new TextureKey(asset,flip));
    }
    void add(String asset,byte[] bytes) throws IOException {
        if(Files.exists(resolve(asset)) || files.putIfAbsent(asset,bytes)!=null)
            throw new FileAlreadyExistsException(asset);
    }
    Set<String> outputs() { return files.keySet(); }

    void publish(Runnable commit) {
        publish(commit,false);
    }

    void publish(Runnable commit,boolean editableOutputs) {
        var created=new ArrayList<Path>();
        try {
            for(var entry:files.entrySet()) {
                var path=resolve(entry.getKey());
                if(published && Files.isRegularFile(path) && (editableOutputs || Arrays.equals(Files.readAllBytes(path),entry.getValue()))) continue;
                Files.createDirectories(path.getParent());
                try(var stream=Files.newOutputStream(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
                    created.add(path);
                    stream.write(entry.getValue());
                }
            }
            if(!created.isEmpty()) FileUtil.refreshFor(created.stream().map(Path::toFile).toArray(File[]::new));
            commit.run();
            published=true;
        } catch(IOException | RuntimeException failure) {
            for(Path path:created.reversed()) try { Files.deleteIfExists(path); FileUtil.refreshFor(path.toFile()); }
                catch(IOException rollback) { failure.addSuppressed(rollback); }
            throw new IllegalStateException("Could not publish scene processing result: "+failure.getMessage(),failure);
        }
    }
}
