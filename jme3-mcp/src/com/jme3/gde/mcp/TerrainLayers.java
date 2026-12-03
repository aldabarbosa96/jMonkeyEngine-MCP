package com.jme3.gde.mcp;

import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.gde.core.undoredo.AbstractUndoableSceneEdit;
import com.jme3.gde.core.undoredo.SceneUndoRedoManager;
import com.jme3.gde.terraineditor.api.TerrainEditorAccess;
import com.jme3.gde.terraineditor.api.TerrainPaint;
import com.jme3.material.Material;
import com.jme3.terrain.geomipmap.TerrainQuad;
import com.jme3.terrain.geomipmap.TerrainGrid;
import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import java.util.*;
import org.openide.util.Lookup;

final class TerrainLayers {
    static final Map<String,Object> SLOT=Map.of("type","integer","minimum",0,"maximum",11);
    private record Edit(Runnable undo,Runnable redo,int pixels,boolean changed) {}

    static Object call(String name,Map<String,Object> args) throws Exception {
        var app=SceneTools.onEdt(SceneApplication::getApplication);
        SceneRequests.commit();
        return SceneTools.onEdt(()->{
            var scene=app.getCurrentSceneRequest();
            if(scene==null || !TerrainEditorAccess.owns(scene.getRequester())) throw new IllegalStateException("Open a terrain");
            SceneTools.requireActive(app,scene);
            int slot=args.containsKey("layer") ? TerrainInspector.index(args.get("layer"),12) : 0;
            if(name.equals("save_terrain")) {
                if(scene.getDataObject().isModified()) SceneTools.render(app,()->{TerrainEditorAccess.save(scene.getRequester());return null;});
                return Map.of("saved",true);
            }
            if(name.equals("select_terrain_layer")) {
                SceneTools.render(app,()->{requireLayer(terrain(scene).getMaterial(),slot);return null;});
                TerrainEditorAccess.refreshLayers(scene.getRequester(),slot);
                return Map.of("layer",slot);
            }
            if(!scene.getDataObject().getPrimaryFile().canWrite()) throw new IllegalStateException("Read-only terrain");
            var history=Lookup.getDefault().lookup(SceneUndoRedoManager.class);
            if(history==null) throw new IllegalStateException("Terrain history unavailable");
            var edit=SceneTools.render(app,()->prepare(scene,name,slot,args));
            boolean refresh=!name.equals("paint_terrain");
            if(edit.changed) {
                history.addEdit(scene,new AbstractUndoableSceneEdit() {
                    @Override public String getPresentationName(){return name+" "+slot;}
                    @Override public boolean canUndo(){return super.canUndo() && scene==app.getCurrentSceneRequest();}
                    @Override public boolean canRedo(){return super.canRedo() && scene==app.getCurrentSceneRequest();}
                    @Override public void sceneUndo(){edit.undo.run();}
                    @Override public void sceneRedo(){edit.redo.run();}
                    @Override public void awtUndo(){updated(scene,slot,refresh);}
                    @Override public void awtRedo(){updated(scene,slot,refresh);}
                });
                updated(scene,slot,refresh);
            }
            return Map.of("layer",slot,"changed",edit.changed,"changedPixels",edit.pixels);
        });
    }

    private static void updated(SceneRequest scene,int slot,boolean refresh) {
        scene.getDataObject().setModified(true);
        if(refresh) TerrainEditorAccess.refreshLayers(scene.getRequester(),slot);
    }

    private static TerrainQuad terrain(SceneRequest scene) {
        if(!(TerrainInspector.firstTerrain(scene.getRootNode()) instanceof TerrainQuad q) || q instanceof TerrainGrid)
            throw new IllegalArgumentException("Expected a finite TerrainQuad");
        SceneTools.requireEditableInstance(q);
        if(q.getMaterial()==null || !"Common/MatDefs/Terrain/TerrainLighting.j3md".equals(q.getMaterial().getMaterialDef().getAssetName()))
            throw new IllegalArgumentException("Expected the native TerrainLighting material");
        return q;
    }

    private static String key(String prefix,int i){return i==0 ? prefix : prefix+"_"+i;}
    private static String scale(int i){return "DiffuseMap_"+i+"_scale";}
    private static void requireLayer(Material m,int i) {
        if(m.getParam(key("DiffuseMap",i))==null) throw new IllegalArgumentException("Empty layer "+i);
    }

    private static Edit prepare(SceneRequest scene,String name,int slot,Map<String,Object> args) throws Exception {
        var q=terrain(scene);
        var m=q.getMaterial();
        var values=new LinkedHashMap<String,Object>();
        Channel channel=null;
        List<TerrainSculpt.Point> points=List.of();
        float radius=0,weight=0;
        switch(name) {
            case "set_terrain_layer" -> {
                if(args.size()==1) throw new IllegalArgumentException("Provide at least one layer property");
                boolean add=m.getParam(key("DiffuseMap",slot))==null;
                if(add && !args.containsKey("diffuse")) throw new IllegalArgumentException("New layers need a diffuse texture");
                var assets=new ProcessingAssets(scene.getManager());
                for(String property:List.of("diffuse","normal","alpha")) if(args.containsKey(property)) {
                    String k=switch(property){case "diffuse" -> key("DiffuseMap",slot);case "normal" -> key("NormalMap",slot);default -> key("AlphaMap",slot/4);};
                    if(property.equals("normal") && args.get(property)==null){values.put(k,null);continue;}
                    var tex=assets.texture(scene.getManager(),SceneTools.string(args,property),!property.equals("alpha")).clone();
                    if(property.equals("alpha")) {
                        if(m.getParam(k)!=null) throw new IllegalArgumentException("Blend map already assigned");
                        TerrainPaint.destination(scene.getManager(),tex);
                        TerrainPaint.offset(tex.getImage(),0);
                    } else tex.setWrap(Texture.WrapMode.Repeat);
                    values.put(k,tex);
                }
                if(add || args.containsKey("scale")) values.put(scale(slot),args.containsKey("scale") ? number(args,"scale",Float.MIN_VALUE,Float.MAX_VALUE) : 16.0625f);
                int count=0;
                for(int i=0;i<12;i++) for(String prefix:List.of("DiffuseMap","NormalMap")) {
                    String k=key(prefix,i);
                    if(values.containsKey(k) ? values.get(k)!=null : m.getParam(k)!=null) count++;
                }
                if(count>13) throw new IllegalArgumentException("Native limit is 13 diffuse and normal textures combined");
            }
            case "set_terrain_surface" -> {
                if(args.isEmpty()) throw new IllegalArgumentException("Provide shininess or triplanar");
                if(args.containsKey("shininess")) values.put("Shininess",number(args,"shininess",0,Float.MAX_VALUE));
                if(args.containsKey("triplanar")) {
                    if(!(args.get("triplanar") instanceof Boolean enabled)) throw new IllegalArgumentException("Expected boolean");
                    var old=m.getParam("useTriPlanarMapping");
                    if(enabled!=(old!=null && Boolean.TRUE.equals(old.getValue()))) {
                        values.put("useTriPlanarMapping",enabled);
                        for(int i=0;i<12;i++) if(m.getParam(key("DiffuseMap",i))!=null) {
                            var param=m.getParam(scale(i));
                            float current=param==null ? 1f : (Float)param.getValue();
                            float converted=enabled ? current/q.getTerrainSize() : current*q.getTerrainSize();
                            if(!Float.isFinite(converted)) throw new IllegalArgumentException("Scale out of range");
                            values.put(scale(i),converted);
                        }
                    }
                }
            }
            case "remove_terrain_layer" -> {
                requireLayer(m,slot);
                int occupied=0;
                for(int i=0;i<12;i++) if(m.getParam(key("DiffuseMap",i))!=null) occupied++;
                if(occupied==1) throw new IllegalArgumentException("Keep at least one diffuse layer");
                values.put(key("DiffuseMap",slot),null); values.put(key("NormalMap",slot),null); values.put(scale(slot),null);
                if(m.getParam(key("AlphaMap",slot/4))!=null) channel=channel(scene,m,slot);
            }
            case "paint_terrain" -> {
                requireLayer(m,slot);
                radius=number(args,"radius",Float.MIN_VALUE,50); weight=number(args,"strength",Float.MIN_VALUE,1);
                String mode=SceneTools.string(args,"mode");
                if(mode.equals("erase")) weight=-weight;
                else if(!mode.equals("paint")) throw new IllegalArgumentException("Expected paint or erase");
                if(!(args.get("points") instanceof List<?> input) || input.isEmpty() || input.size()>128)
                    throw new IllegalArgumentException("Provide 1 to 128 grid points");
                points=input.stream().map(p->TerrainSculpt.Point.read(p,q.getTerrainSize())).toList();
                channel=channel(scene,m,slot);
                var sc=q.getWorldScale();
                if(!(sc.x>0 && sc.z>0 && Float.isFinite(sc.x) && Float.isFinite(sc.z))) throw new IllegalArgumentException("Invalid scale");
                double w=Math.min(channel.image.getWidth(),2+2d*radius*channel.image.getWidth()/(q.getTerrainSize()*sc.x));
                double h=Math.min(channel.image.getHeight(),2+2d*radius*channel.image.getHeight()/(q.getTerrainSize()*sc.z));
                if(w*h*points.size()>16_777_216) throw new IllegalArgumentException("Reduce brush footprint or stroke length");
            }
            default -> throw new IllegalArgumentException(name);
        }
        if(changesBlendReferences(values) || channel!=null) checkAliases(m,values);
        var before=new LinkedHashMap<String,Object>();
        for(var it=values.entrySet().iterator();it.hasNext();) {
            var e=it.next(); var p=m.getParam(e.getKey()); Object old=p==null ? null : p.getValue();
            if(Objects.equals(old,e.getValue())) it.remove(); else before.put(e.getKey(),old);
        }
        final Channel ch=channel;
        var previous=ch==null ? null : ch.read();
        byte[] next;
        try {
            apply(m,values);
            if(ch!=null) {
                if(name.equals("remove_terrain_layer")) ch.write(new byte[previous.length]);
                else for(var p:points) TerrainPaint.stamp(q,slot,p.x(),p.z(),radius,weight);
            }
            next=ch==null ? null : ch.read();
        } catch(RuntimeException failure) {
            apply(m,before);
            if(ch!=null) ch.write(previous);
            throw failure;
        }
        var patch=ch==null ? null : Patch.between(ch,previous,next);
        if(patch!=null) TerrainEditorAccess.markPaint(scene.getRequester(),slot);
        return new Edit(()->{apply(m,before);restore(scene,slot,patch,false);},
                ()->{apply(m,values);restore(scene,slot,patch,true);},
                patch==null ? 0 : patch.changed,patch!=null || !values.isEmpty());
    }

    private static boolean changesBlendReferences(Map<String,Object> values) {
        return values.values().stream().anyMatch(Texture.class::isInstance);
    }

    private static void restore(SceneRequest scene,int slot,Patch patch,boolean forward) {
        if(patch!=null) {
            patch.write(forward ? patch.after : patch.before);
            TerrainEditorAccess.markPaint(scene.getRequester(),slot);
        }
    }

    /** Retain only the changed channel in the bounding rectangle for native undo. */
    private record Patch(Channel channel,int left,int top,int width,int changed,byte[] before,byte[] after) {
        static Patch between(Channel channel,byte[] old,byte[] next) {
            int stride=channel.image.getWidth(),left=stride,top=channel.image.getHeight(),right=-1,bottom=-1,count=0;
            for(int i=0;i<old.length;i++) if(old[i]!=next[i]) {
                int x=i%stride,y=i/stride;
                left=Math.min(left,x);right=Math.max(right,x);top=Math.min(top,y);bottom=y;count++;
            }
            if(count==0) return null;
            int width=right-left+1;
            byte[] a=new byte[width*(bottom-top+1)],b=new byte[a.length];
            for(int y=top;y<=bottom;y++) {
                System.arraycopy(old,y*stride+left,a,(y-top)*width,width);
                System.arraycopy(next,y*stride+left,b,(y-top)*width,width);
            }
            return new Patch(channel,left,top,width,count,a,b);
        }
        void write(byte[] pixels) {
            var data=channel.image.getData(0);
            for(int i=0;i<pixels.length;i++) {
                int index=(top+i/width)*channel.image.getWidth()+left+i%width;
                data.put(4*index+channel.offset,pixels[i]);
            }
            channel.image.setUpdateNeeded();
        }
    }

    private static void apply(Material m,Map<String,Object> values) {
        values.forEach((key,value)->{
            if(value==null) m.clearParam(key);
            else if(value instanceof Texture t) m.setTexture(key,t);
            else m.setParam(key,m.getMaterialDef().getMaterialParam(key).getVarType(),value);
        });
    }

    private static float number(Map<String,Object> args,String key,float min,float max) {
        if(args.get(key) instanceof Number n && n.floatValue()>=min && n.floatValue()<=max) return n.floatValue();
        throw new IllegalArgumentException("Invalid "+key);
    }

    private static void checkAliases(Material m,Map<String,Object> values) {
        var alpha=new HashSet<String>(); var others=new HashSet<String>();
        for(var p:m.getMaterialDef().getMaterialParams()) {
            String k=p.getName(); var current=m.getParam(k);
            Object v=values.getOrDefault(k,current==null ? null : current.getValue());
            if(!(v instanceof Texture t) || t.getKey()==null) continue;
            String asset=t.getKey().getName().replaceFirst("^/","").toLowerCase(Locale.ROOT);
            if(k.startsWith("AlphaMap")) {
                if(!alpha.add(asset)) throw new IllegalArgumentException("Blend maps must use distinct PNGs");
            } else others.add(asset);
        }
        if(!Collections.disjoint(alpha,others)) throw new IllegalArgumentException("Use separate blend and surface texture files");
    }

    private record Channel(Image image,int offset) {
        byte[] read(){
            byte[] result=new byte[Math.multiplyExact(image.getWidth(),image.getHeight())];
            var buf=image.getData(0);
            for(int i=0;i<result.length;i++) result[i]=buf.get(4*i+offset);
            return result;
        }
        void write(byte[] values){
            var buf=image.getData(0);
            for(int i=0;i<values.length;i++) buf.put(4*i+offset,values[i]);
            image.setUpdateNeeded();
        }
    }

    private static Channel channel(SceneRequest scene,Material m,int slot) throws Exception {
        var p=m.getTextureParam(key("AlphaMap",slot/4));
        if(p==null) throw new IllegalArgumentException("Assign a project alpha PNG for this group of four layers");
        var tex=p.getTextureValue(); TerrainPaint.destination(scene.getManager(),tex);
        var image=tex.getImage();
        if((long)image.getWidth()*image.getHeight()>16_777_216) throw new IllegalArgumentException("Blend map exceeds 16 megapixels");
        return new Channel(image,TerrainPaint.offset(image,slot%4));
    }
}
