package com.jme3.gde.mcp;

import com.jme3.gde.terraineditor.api.TerrainEditorAccess;
import com.jme3.export.binary.BinaryExporter;
import com.jme3.gde.core.assets.*;
import com.jme3.gde.core.scene.*;
import com.jme3.gde.scenecomposer.SceneComposerTopComponent;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.*;
import org.netbeans.api.project.ui.OpenProjects;
import org.openide.filesystems.*;
import org.openide.loaders.DataObject;

final class SceneDocuments {
    static final Set<String> TOOLS = Set.of("list_scene_documents","open_scene","open_terrain","create_terrain","close_terrain","create_scene","save_scene_as","close_scene");
    private static boolean composer(SceneRequest r) {
        return r!=null && r.isDisplayed() && r.getRequester() instanceof SceneComposerTopComponent;
    }

    private static boolean terrain(SceneRequest r) {
        return r!=null && r.isDisplayed() && TerrainEditorAccess.owns(r.getRequester());
    }

    synchronized Object call(SceneApplication app,String name,Map<String,Object> args) throws Exception {
        var thread=Thread.currentThread();
        var previous=thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(org.openide.util.Lookup.getDefault().lookup(ClassLoader.class));
            return perform(app,name,args);
        } finally { thread.setContextClassLoader(previous); }
    }

    private Object perform(SceneApplication app,String name,Map<String,Object> args) throws Exception {
        SceneRequest current = SceneTools.onEdt(app::getCurrentSceneRequest);
        var projects = new TreeMap<String,ProjectAssetManager>();
        for (var p : OpenProjects.getDefault().getOpenProjects()) {
            var m = p.getLookup().lookup(ProjectAssetManager.class);
            if (m!=null && m.getAssetFolder()!=null) projects.put(m.getAssetFolder().getPath(),m);
        }
        if (current!=null && (current.getRequester() instanceof SceneComposerTopComponent || TerrainEditorAccess.owns(current.getRequester())) && current.getManager()!=null) projects.put(current.getManager().getAssetFolder().getPath(),current.getManager());
        if (name.equals("list_scene_documents")) {
            var rows = new ArrayList<Object>();
            for (var e : projects.entrySet()) rows.add(Map.of("project",e.getKey(),"scenes",Arrays.asList(e.getValue().getModels(false))));
            var active = SceneTools.onEdt(() -> {
                if ((!composer(current) && !terrain(current)) || current!=app.getCurrentSceneRequest()) return Map.of();
                var rootType=SceneTools.render(app,() -> current.getDataObject().getLookup().lookup(AssetData.class)
                        .loadAsset().getClass().getSimpleName());
                return Map.of("project",current.getManager().getAssetFolder().getPath(),"asset",key(current),"rootType",rootType,
                        "editor",terrain(current) ? "Terrain Editor" : "Scene Composer",
                        "modified",current.getDataObject().isModified(),"writable",current.getDataObject().getPrimaryFile().canWrite());
            });
            return Map.of("projects",rows,"active",active);
        }
        boolean createTerrain=name.equals("create_terrain");
        boolean openTerrain = createTerrain || name.equals("open_terrain");
        String policy = (String)args.getOrDefault("onModified","cancel");
        if (openTerrain && !policy.equals("cancel")) throw new IllegalArgumentException("Save the active editor first");
        if (!Set.of("save","discard","cancel").contains(policy)) throw new IllegalArgumentException("Invalid onModified policy");
        if (name.equals("close_scene") || name.equals("close_terrain")) {
            boolean closeTerrain=name.equals("close_terrain");
            SceneTools.onEdt(() -> {
                if (closeTerrain ? !terrain(current) : !composer(current)) throw new IllegalStateException("Open a document in the requested editor");
                SceneTools.requireActive(app,current);
                settle(app,current,policy);
                app.closeScene(current);
                return null;
            });
            await(app,current,null,false);
            return Map.of("closed",key(current));
        }
        var manager = args.containsKey("project") ? projects.get(SceneTools.string(args,"project"))
                : (composer(current) || (openTerrain && terrain(current))) ? current.getManager() : null;
        if (manager==null) throw new IllegalArgumentException("Choose a project from list_scene_documents");
        if (name.equals("list_assets")) {
            var paths=new TreeSet<String>();
            for (var files=manager.getAssetFolder().getChildren(true);files.hasMoreElements();) {
                var f=files.nextElement();
                if (f.isData()) paths.add(manager.getRelativeAssetPath(f.getPath()));
            }
            return paths;
        }
        String asset = SceneTools.string(args,"asset");
        if (!asset.endsWith(".j3o") || asset.contains("\\") || asset.contains(":") ||
                Arrays.stream(asset.split("/",-1)).anyMatch(s -> s.isBlank() || s.equals(".") || s.equals("..")))
            throw new IllegalArgumentException("Expected a relative project .j3o path");
        Path root = FileUtil.toFile(manager.getAssetFolder()).toPath().toRealPath();
        Path path = root.resolve(asset);
        if (!path.getParent().toRealPath().startsWith(root) || Files.isSymbolicLink(path))
            throw new IllegalArgumentException("Choose an existing folder inside the project");
        boolean open = name.equals("open_terrain") || name.equals("open_scene");
        if (open && (openTerrain ? terrain(current) : composer(current)) && manager==current.getManager() && asset.equals(key(current))) return Map.of("opened",asset);
        if (!open && Files.exists(path,LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(asset);
        // Prepare the destination before allowing any discard of the document being replaced.
        if (current!=null && current.getDataObject()!=null && current.getDataObject().isModified()
                && policy.equals("cancel") && !name.equals("save_scene_as")) throw new IllegalStateException("Document has unsaved changes");
        byte[] bytes = null;
        List<String> createdFiles=List.of();
        if (createTerrain) {
            createdFiles=TerrainDocuments.create(app,current,manager,asset,args);
        } else if (!open) {
            if (name.equals("save_scene_as")) {
                if (!composer(current) || manager!=current.getManager()) throw new IllegalArgumentException("Save as in the active project");
                bytes = SceneTools.render(app,() -> {
                    SceneTools.requireActive(app,current);
                    return encode((Spatial)current.getDataObject().getLookup().lookup(AssetData.class).loadAsset());
                });
            } else bytes = encode(new Node(path.getFileName().toString().replaceFirst("\\.j3o$","")));
            // Publish a complete file without replacing an existing asset.
            Path temp = Files.createTempFile(path.getParent(),".jme-mcp-",".tmp");
            try {
                Files.write(temp,bytes);
                Files.move(temp,path);
            } finally { Files.deleteIfExists(temp); }
        }
        FileUtil.refreshFor(path.getParent().toFile());
        var file = FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));
        if (file==null) throw new IllegalArgumentException("Scene file unavailable: "+asset);
        var object=DataObject.find(file);
        if (!(object instanceof BinaryModelDataObject doc)) throw new IllegalArgumentException("Expected SDK binary model, got "+object.getClass().getName());
        var owner=doc.getLookup().lookup(ProjectAssetManager.class);
        if (owner!=null && owner!=manager) throw new IllegalArgumentException("Asset belongs to another project");
        if (owner==null) doc.getLookupContents().add(manager);
        manager.deleteFromCache(doc.getAssetKey());
        Spatial model = doc.loadAsset();
        if (model==null) throw new IllegalStateException("Could not load "+asset);
        if (openTerrain) {
            // A detached model can be inspected before the Canvas has started rendering.
            boolean hasTerrain = current != null && current.getDataObject() == doc
                    ? SceneTools.render(app, () -> TerrainInspector.firstTerrain(model) != null)
                    : TerrainInspector.firstTerrain(model) != null;
            if (!hasTerrain) throw new IllegalArgumentException("The selected document contains no terrain");
        }
        final byte[] snapshot = bytes;
        SceneTools.onEdt(() -> {
            if (app.getCurrentSceneRequest()!=current) throw new IllegalStateException("Document changed");
            if (current!=null && current.getDataObject()!=null && current.getDataObject().isModified()) {
                if (!composer(current)) throw new IllegalStateException("Save the active editor first");
                if (name.equals("save_scene_as")) {
                    boolean same = SceneTools.render(app,() -> Arrays.equals(snapshot,
                            encode((Spatial)current.getDataObject().getLookup().lookup(AssetData.class).loadAsset())));
                    if (!same) throw new IllegalStateException("Scene changed during save as; copy saved at "+asset);
                    settle(app,current,"discard");
                } else settle(app,current,policy);
            }
            if (current==null && app.getContext() instanceof com.jme3.system.JmeCanvasContext) {
                var viewer=com.jme3.gde.core.sceneviewer.SceneViewerTopComponent.findInstance();
                viewer.open();
                viewer.requestVisible();
            }
            if (openTerrain) TerrainEditorAccess.open(model,doc,manager);
            else SceneComposerTopComponent.findInstance().openScene(model,doc,manager);
            return null;
        });
        await(app,current,doc,openTerrain);
        if(createTerrain) return Map.of("opened",asset,"project",manager.getAssetFolder().getPath(),"outputs",createdFiles);
        return Map.of("opened",asset,"project",manager.getAssetFolder().getPath());
    }
    private static byte[] encode(Spatial model) throws Exception {
        var out = new ByteArrayOutputStream();
        BinaryExporter.getInstance().save(model,out);
        return out.toByteArray();
    }
    private static String key(SceneRequest scene) {
        return scene.getManager().getRelativeAssetPath(scene.getDataObject().getPrimaryFile().getPath());
    }
    private static void settle(SceneApplication app,SceneRequest scene,String policy) throws Exception {
        if (!scene.getDataObject().isModified()) return;
        switch (policy) {
            case "save" -> SceneTools.render(app,() -> {
                try {
                    if (terrain(scene)) TerrainEditorAccess.save(scene.getRequester());
                    else scene.getDataObject().getLookup().lookup(AssetData.class).saveAsset();
                }
                catch (java.io.IOException e) { java.awt.EventQueue.invokeLater(() -> scene.getDataObject().setModified(true)); throw e; }
                return null;
            });
            case "discard" -> scene.getDataObject().setModified(false);
            default -> throw new IllegalStateException("Document has unsaved changes");
        }
    }
    private static void await(SceneApplication app,SceneRequest previous,DataObject target,boolean openTerrain) throws Exception {
        long end = System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        do {
            if (SceneTools.onEdt(() -> {
                var r=app.getCurrentSceneRequest();
                return target==null ? r!=previous : (openTerrain ? terrain(r) : composer(r)) && r.getDataObject()==target;
            })) return;
            Thread.sleep(25);
        } while (System.nanoTime()<end);
        throw new IllegalStateException("Editor transition was not confirmed");
    }
}
