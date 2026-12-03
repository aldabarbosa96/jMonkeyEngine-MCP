package com.jme3.gde.mcp;

import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.gde.core.undoredo.AbstractUndoableSceneEdit;
import com.jme3.gde.core.undoredo.SceneUndoRedoManager;
import com.jme3.gde.terraineditor.api.TerrainBrush;
import com.jme3.gde.terraineditor.api.TerrainEditorAccess;
import com.jme3.math.Vector2f;
import com.jme3.math.Vector3f;
import com.jme3.terrain.geomipmap.TerrainGrid;
import com.jme3.terrain.geomipmap.TerrainQuad;
import java.util.*;
import org.openide.util.Lookup;

final class TerrainSculpt {
    static final Map<String,Object> POINT = Map.of("type","array","minItems",2,"maxItems",2,
            "items",Map.of("type","integer","minimum",0));
    static final Map<String,Object> FIELDS = Map.ofEntries(
            Map.entry("brush",Map.of("enum",Arrays.stream(TerrainBrush.values()).map(Enum::name).toList())),
            Map.entry("points",Map.of("type","array","minItems",1,"maxItems",128,"items",POINT)),
            Map.entry("radius",Map.of("type","number","exclusiveMinimum",0,"maximum",50)),
            Map.entry("strength",Map.of("type","number","exclusiveMinimum",0,"maximum",1)),
            Map.entry("height",Map.of("type","number")), Map.entry("reference",POINT), Map.entry("end",POINT), Map.entry("endHeightOffset",Map.of("type","number")),
            Map.entry("precise",Map.of("type","boolean")),Map.entry("contain",Map.of("type","boolean")),
            Map.entry("octaves",Map.of("type","integer","minimum",1,"maximum",16)),
            Map.entry("lacunarity",Map.of("type","number","minimum",1.1,"maximum",16)),
            Map.entry("density",Map.of("type","number","minimum",0,"maximum",1)));

    static Object call(String name, Map<String,Object> args) throws Exception {
        var app = SceneTools.onEdt(SceneApplication::getApplication);
        SceneRequests.commit();
        return SceneTools.onEdt(() -> {
            var scene = app.getCurrentSceneRequest();
            if (scene == null || !TerrainEditorAccess.owns(scene.getRequester()))
                throw new IllegalStateException("Open a document in Terrain Editor");
            SceneTools.requireActive(app,scene);
            var history = Lookup.getDefault().lookup(SceneUndoRedoManager.class);
            if (history == null) throw new IllegalStateException("Terrain history unavailable");
            if (name.equals("sculpt_terrain")) {
                if (!scene.getDataObject().getPrimaryFile().canWrite()) throw new IllegalStateException("Read-only terrain document");
                var edit = SceneTools.render(app, () -> stroke(scene,args));
                if (!edit.locations.isEmpty()) {
                    history.addEdit(scene, new AbstractUndoableSceneEdit() {
                        @Override public String getPresentationName() { return "Terrain " + edit.brush; }
                        @Override public boolean canUndo() { return super.canUndo() && app.getCurrentSceneRequest() == scene; }
                        @Override public boolean canRedo() { return super.canRedo() && app.getCurrentSceneRequest() == scene; }
                        @Override public void sceneUndo() { edit.restore(edit.before); }
                        @Override public void sceneRedo() { edit.restore(edit.after); }
                        @Override public void awtUndo() { scene.getDataObject().setModified(true); }
                        @Override public void awtRedo() { scene.getDataObject().setModified(true); }
                    });
                    scene.getDataObject().setModified(true);
                }
                return Map.of("brush",edit.brush.name(),"changedVertices",edit.locations.size());
            }
            if (name.equals("undo_terrain")) history.undo();
            if (name.equals("redo_terrain")) history.redo();
            return Map.of("canUndo",history.canUndo(),"canRedo",history.canRedo(),
                    "undoLabel",history.getUndoPresentationName(),"redoLabel",history.getRedoPresentationName());
        });
    }

    private record Edit(TerrainBrush brush,TerrainQuad terrain,List<Vector2f> locations,
                        List<Float> before,List<Float> after) {
        void restore(List<Float> values) {
            terrain.setHeight(locations,values);
            terrain.updateModelBound();
        }
    }

    record Point(int x,int z) {
        static Point read(Object value,int size) {
            if (!(value instanceof List<?> p) || p.size()!=2) throw new IllegalArgumentException("Expected grid point [x,z]");
            return new Point(TerrainInspector.index(p.get(0),size),TerrainInspector.index(p.get(1),size));
        }
        Vector2f offset(TerrainQuad q) {
            int half=q.getTerrainSize()/2;
            return new Vector2f((x-half)*q.getWorldScale().x,(z-half)*q.getWorldScale().z);
        }
        Vector3f marker(TerrainQuad q) {
            var p=offset(q);
            return new Vector3f(p.x,q.getHeightmapHeight(p)*q.getWorldScale().y,p.y).addLocal(q.getWorldTranslation());
        }
    }

    private static Edit stroke(SceneRequest scene, Map<String,Object> args) {
        if (!(TerrainInspector.firstTerrain(scene.getRootNode()) instanceof TerrainQuad q) || q instanceof TerrainGrid)
            throw new IllegalArgumentException("Sculpting requires a finite TerrainQuad");
        SceneTools.requireEditableInstance(q);
        var brush=TerrainBrush.valueOf(SceneTools.string(args,"brush"));
        var options=switch (brush) {
            case level -> Set.of("height","reference","precise");
            case slope -> Set.of("reference","end","endHeightOffset","precise","contain");
            case rough -> Set.of("octaves","density","lacunarity");
            default -> Set.of();
        };
        for (String key:args.keySet())
            if (!Set.of("points","brush","radius","strength").contains(key) && !options.contains(key))
                throw new IllegalArgumentException("Unsupported option for " + brush + ": " + key);
        float radius=number(args,"radius",0,50), strength=number(args,"strength",0,1);
        if (radius<=0 || strength<=0) throw new IllegalArgumentException("Radius and strength must be positive");
        var scale=q.getWorldScale();
        if (!Vector3f.isValidVector(scale) || scale.x<=0 || scale.y<=0 || scale.z<=0)
            throw new IllegalArgumentException("Expected positive terrain scale");
        int size=q.getTerrainSize();
        if (!(args.get("points") instanceof List<?> input) || input.isEmpty() || input.size()>128)
            throw new IllegalArgumentException("Provide 1 to 128 ordered grid points");
        var points=input.stream().map(p -> Point.read(p,size)).toList();
        double rx=Math.ceil(radius/(double)scale.x)+1, rz=Math.ceil(radius/(double)scale.z)+1;
        if ((2*rx+1)*(2*rz+1)*points.size()>65536)
            throw new IllegalArgumentException("Stroke too large; reduce radius or point count");
        float lacunarity=args.containsKey("lacunarity") ? number(args,"lacunarity",1.1f,16) : 2;
        float density=args.containsKey("density") ? number(args,"density",0,1) : 0.1f;
        int octaves=args.containsKey("octaves") ? TerrainInspector.index(args.get("octaves"),17) : 6;
        if (octaves==0) throw new IllegalArgumentException("Octaves must be positive");
        double noiseSide=2*Math.max(radius,Math.max(rx,rz))+32;
        if (brush==TerrainBrush.rough && noiseSide*noiseSide*points.size()*
                Math.ceil(Math.log((1<<octaves)/0.2)/Math.log(lacunarity))>4_000_000)
            throw new IllegalArgumentException("Noise footprint too large for one stroke");
        boolean precise=flag(args,"precise"), contain=flag(args,"contain");
        Vector3f reference=null, end=null;
        if (args.containsKey("reference")) reference=Point.read(args.get("reference"),size).marker(q);
        if (brush==TerrainBrush.level) {
            if (args.containsKey("height") == (reference!=null))
                throw new IllegalArgumentException("Level requires exactly one height or reference point");
            if (reference==null) {
                float y=number(args,"height",-Float.MAX_VALUE,Float.MAX_VALUE)*scale.y+q.getWorldTranslation().y;
                if (!Float.isFinite(y)) throw new IllegalArgumentException("Height exceeds terrain range");
                reference=new Vector3f(0,y,0);
            }
        }
        if (brush==TerrainBrush.slope) {
            end=Point.read(args.get("end"),size).marker(q);
            if (args.containsKey("endHeightOffset")) {
                end.y+=number(args,"endHeightOffset",-Float.MAX_VALUE,Float.MAX_VALUE);
                if (!Float.isFinite(end.y)) throw new IllegalArgumentException("Slope endpoint exceeds terrain range");
            }
            if (reference==null || (reference.x==end.x && reference.z==end.z))
                throw new IllegalArgumentException("Slope requires two distinct markers");
        }
        // Capture the union once. Overlapping stamps must undo to the pre-stroke values.
        var snapshot=new LinkedHashMap<Vector2f,Float>();
        for (var point:points) {
            for (int z=Math.max(0,point.z-(int)rz); z<=Math.min(size-1,point.z+(int)rz); z++)
                for (int x=Math.max(0,point.x-(int)rx); x<=Math.min(size-1,point.x+(int)rx); x++)
                    snapshot.computeIfAbsent(new Point(x,z).offset(q),q::getHeightmapHeight);
        }
        var edit=new Edit(brush,q,new ArrayList<>(),new ArrayList<>(),new ArrayList<>());
        try {
            for (var p:points)
                brush.stamp(scene.getJmeNode(),p.marker(q),radius,strength,reference,end,precise,contain,lacunarity,octaves,density);
            snapshot.forEach((p,old)->{
                float value=q.getHeightmapHeight(p);
                if (!Float.isFinite(value)) throw new IllegalStateException("Brush produced non-finite terrain heights");
                if (Float.compare(old,value)!=0) {
                    edit.locations.add(p); edit.before.add(old); edit.after.add(value);
                }
            });
            return edit;
        } catch (RuntimeException failure) {
            q.setHeight(new ArrayList<>(snapshot.keySet()),new ArrayList<>(snapshot.values()));
            q.updateModelBound();
            throw failure;
        }
    }

    private static float number(Map<String,Object> args,String key,float min,float max) {
        if (args.get(key) instanceof Number n && Float.isFinite(n.floatValue()) && n.floatValue()>=min && n.floatValue()<=max)
            return n.floatValue();
        throw new IllegalArgumentException("Invalid "+key);
    }

    private static boolean flag(Map<String,Object> args,String key) {
        if (args.getOrDefault(key,false) instanceof Boolean b) return b;
        throw new IllegalArgumentException("Expected boolean "+key);
    }
}
