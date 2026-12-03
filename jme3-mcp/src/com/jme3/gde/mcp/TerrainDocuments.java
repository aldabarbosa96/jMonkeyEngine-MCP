package com.jme3.gde.mcp;

import com.jme3.export.binary.BinaryExporter;
import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.gde.core.undoredo.AbstractUndoableSceneEdit;
import com.jme3.gde.core.undoredo.SceneUndoRedoManager;
import com.jme3.gde.terraineditor.api.TerrainEditorAccess;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.terrain.geomipmap.TerrainGrid;
import com.jme3.terrain.geomipmap.TerrainQuad;
import java.io.ByteArrayOutputStream;
import java.util.*;
import org.openide.util.Lookup;

final class TerrainDocuments {
    static final Map<String,String> OPERATIONS=Map.of("rename_terrain","renameTerrain","set_terrain_lod","terrainProperties",
            "generate_terrain_entropy","entropy","add_terrain_sky","sky");

    static Map<String,Object> fields(String operation) {
        var result=new LinkedHashMap<String,Object>();
        ProcessorRegistry.options.get(operation).forEach((name,type)->{
            if (operation.equals("terrainProperties") && name.equals("quadrant")) return;
            result.put(name,switch(type) {
                case "number","integer","boolean" -> Map.of("type",type);
                case "vector3" -> Map.of("type","array","minItems",3,"maxItems",3,"items",Map.of("type","number"));
                default -> type.contains("|") ? Map.of("enum",List.of(type.split("\\|"))) : Map.of("type","string","minLength",1);
            });
        });
        return result;
    }

    static List<String> create(SceneApplication app,SceneRequest current,ProjectAssetManager manager,String asset,Map<String,Object> args) throws Exception {
        var opts=new LinkedHashMap<>(args);
        for(String key:List.of("project","asset")) opts.remove(key);
        String mode=SceneTools.string(opts,"mode");
        opts.remove("mode");
        String stem=asset.substring(0,asset.length()-4);
        opts.putIfAbsent("name",stem.substring(stem.lastIndexOf('/')+1));
        opts.putIfAbsent("destination","Textures/terrain-alpha/"+stem);
        SceneProcessing.validateOptions("terrain",opts);
        if (!Set.of("flat","hills","heightmap").contains(mode)) throw new IllegalArgumentException("Invalid terrain mode");
        if (!mode.equals("hills") && !Collections.disjoint(opts.keySet(),Set.of("hills","seed","minRadius","maxRadius","flattening")))
            throw new IllegalArgumentException("Hill parameters require hills mode");
        if (!mode.equals("heightmap") && !Collections.disjoint(opts.keySet(),Set.of("heightMap","heightScale","smooth")))
            throw new IllegalArgumentException("Image parameters require heightmap mode");
        if (mode.equals("heightmap")) SceneTools.string(opts,"heightMap");
        if (mode.equals("hills")) opts.putIfAbsent("hills",10);
        if (opts.get("flattening") instanceof Number n && n.doubleValue()!=n.byteValue())
            throw new IllegalArgumentException("The wizard's flattening seed must fit a signed byte");
        int size=((Number)opts.getOrDefault("size",129)).intValue();
        int alpha=((Number)opts.getOrDefault("alphaSize",256)).intValue();
        if (size>2049 || alpha>4096 || size<3 || alpha<1 ||
                160L*size*size+32L*alpha*alpha>Runtime.getRuntime().maxMemory()/2)
            throw new IllegalArgumentException("Terrain dimensions exceed the SDK creation budget");
        double radius=((Number)opts.getOrDefault("maxRadius",Math.max(((Number)opts.getOrDefault("minRadius",2)).doubleValue(),size/4))).doubleValue();
        if (mode.equals("hills") && radius*radius*((Number)opts.get("hills")).doubleValue()>50_000_000)
            throw new IllegalArgumentException("Reduce hill count or maximum radius");
        var files=new ProcessingAssets(manager);
        var root=new Node(stem.substring(stem.lastIndexOf('/')+1));
        root.attachChild(TerrainProcessing.create("terrain",manager,opts,files));
        var out=new ByteArrayOutputStream();
        new BinaryExporter().save(root,out);
        files.add(asset,out.toByteArray());
        SceneRequests.commit();
        files.publish(()->{
            try {
                boolean unchanged=SceneTools.onEdt(()->app.getCurrentSceneRequest()==current &&
                        (current==null || current.getDataObject()==null || !current.getDataObject().isModified()));
                if(!unchanged) throw new IllegalStateException("Active document changed during terrain generation");
            } catch(RuntimeException failure) { throw failure; }
            catch(Exception failure) { throw new IllegalStateException("Could not verify the active document",failure); }
        });
        return List.copyOf(files.outputs());
    }

    private static void markRenameMaps(SceneRequest scene,Spatial owner,String op) {
        if(!op.equals("renameTerrain")) return;
        var material=((TerrainQuad)owner).getMaterial();
        for(int i=0;i<3;i++) if(material.getTextureParam(i==0 ? "AlphaMap" : "AlphaMap_"+i)!=null)
            TerrainEditorAccess.markPaint(scene.getRequester(),4*i);
    }

    static Object edit(String tool,Map<String,Object> args) throws Exception {
        var app=SceneTools.onEdt(SceneApplication::getApplication);
        var scene=SceneTools.onEdt(()->{
            var active=app.getCurrentSceneRequest();
            if(active==null || !TerrainEditorAccess.owns(active.getRequester()) || !active.getDataObject().getPrimaryFile().canWrite())
                throw new IllegalStateException("Open a writable terrain document");
            return active;
        });
        String op=OPERATIONS.get(tool);
        Spatial owner=SceneTools.render(app,()->{
            SceneTools.requireActive(app,scene);
            if(op.equals("sky")) {
                if (!(scene.getRootNode() instanceof Node) || scene.getRootNode() instanceof TerrainQuad)
                    throw new IllegalArgumentException("Sky needs a scene root that can contain siblings of the terrain");
                return scene.getRootNode();
            }
            if(!(TerrainInspector.firstTerrain(scene.getRootNode()) instanceof TerrainQuad q)) throw new IllegalArgumentException("Expected TerrainQuad");
            if(q instanceof TerrainGrid && !op.equals("terrainProperties")) throw new IllegalArgumentException("Use a finite terrain for this operation");
            return q;
        });
        var prepared=SceneProcessing.prepare(app,scene,owner,Map.of("operation",op,"phase","apply","options",args),
                spatial->Objects.toString(spatial.getName(),"Terrain"));
        SceneRequests.commit();
        return SceneTools.onEdt(()->{
            SceneTools.requireActive(app,scene);
            var history=Lookup.getDefault().lookup(SceneUndoRedoManager.class);
            if(history==null) throw new IllegalStateException("Terrain history unavailable");
            var change=prepared.change();
            SceneTools.render(app,()->{
                prepared.verify().run();
                change.redo().run();return null;
            });
            history.addEdit(scene,new AbstractUndoableSceneEdit(){
                @Override public String getPresentationName(){return tool;}
                @Override public boolean canUndo(){return super.canUndo() && scene==app.getCurrentSceneRequest();}
                @Override public boolean canRedo(){return super.canRedo() && scene==app.getCurrentSceneRequest();}
                @Override public void sceneUndo(){change.undo().run();markRenameMaps(scene,owner,op);}
                @Override public void sceneRedo(){change.redo().run();markRenameMaps(scene,owner,op);}
                @Override public void awtUndo(){SceneTools.refresh(scene,change,true);}
                @Override public void awtRedo(){SceneTools.refresh(scene,change,false);}
            });
            SceneTools.refresh(scene,change,false);
            var result=new LinkedHashMap<>(change.result());
            result.remove("id");
            return result;
        });
    }
}
