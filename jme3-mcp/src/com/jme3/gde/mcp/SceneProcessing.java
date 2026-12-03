package com.jme3.gde.mcp;

import com.jme3.export.binary.*;
import com.jme3.gde.core.scene.*;
import com.jme3.gde.core.sceneexplorer.nodes.actions.NavigationMeshBuilder;
import com.jme3.math.Transform;
import com.jme3.scene.*;
import com.jme3.terrain.geomipmap.*;
import com.jme3.util.mikktspace.MikktspaceTangentGenerator;
import java.io.*;
import java.util.*;
import java.util.function.Function;
import jme3tools.optimize.*;

final class SceneProcessing {
    static final List<String> OPERATIONS=List.copyOf(ProcessorRegistry.options.keySet());
    record Prepared(SceneTools.Change change,Runnable verify) {}
    record Product(Spatial object, List<Spatial> children, Mesh mesh, List<float[]> entropies) {}
    static Object catalog(SceneRequest scene,Spatial owner) {
        var node=scene.getJmeNode().getChild(owner);
        var actions=new ArrayList<Object>();
        if(node!=null) for(var a:node.getActions(false)) if(a!=null)
            actions.add(ProcessorRegistry.contextAction(a));
        return Map.of("providers",ProcessorRegistry.describe(),"operations",ProcessorRegistry.options,
                "objectType",owner.getClass().getName(),"editable",node!=null && !node.isReadOnly() && scene.getDataObject().getPrimaryFile().canWrite(),
                "contextMenu",actions,"propertySheetTool","get_property_sheet","cameraShortcuts",ProcessorRegistry.cameraShortcuts(),
                "composerControls",ProcessorRegistry.toolbar(com.jme3.gde.scenecomposer.SceneComposerTopComponent.findInstance(),false),
                "viewerControls",ProcessorRegistry.toolbar(com.jme3.gde.core.sceneviewer.SceneViewerTopComponent.findInstance(),true));
    }

    private static byte[] encode(Spatial owner) {
        try(var out=new ByteArrayOutputStream()) { new BinaryExporter().save(owner,out); return out.toByteArray(); }
        catch(IOException e) { throw new IllegalStateException("Could not snapshot the selected object",e); }
    }

    static Prepared prepare(SceneApplication app,SceneRequest scene,Spatial owner,Map<String,Object> args,Function<Spatial,String> id) throws Exception {
        var thread=Thread.currentThread();
        var previous=thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(org.openide.util.Lookup.getDefault().lookup(ClassLoader.class));
            return build(app,scene,owner,args,id);
        } finally {thread.setContextClassLoader(previous);}
    }

    @SuppressWarnings("unchecked")
    private static Prepared build(SceneApplication app,SceneRequest scene,Spatial owner,Map<String,Object> args,Function<Spatial,String> id) throws Exception {
        String op=SceneTools.string(args,"operation"), phase=SceneTools.string(args,"phase");
        if(!OPERATIONS.contains(op) || !List.of("plan","apply").contains(phase)) throw new IllegalArgumentException("Invalid processing request");
        if(!(args.getOrDefault("options",Map.of()) instanceof Map<?,?> raw)) throw new IllegalArgumentException("Expected an options object");
        Map<String,Object> opts=(Map<String,Object>)raw;
        validateOptions(op,opts);
        return prepareProduct(app,scene,owner,id,op,opts);
    }

    static void validateOptions(String op,Map<String,Object> opts) {
        var schema=ProcessorRegistry.options.get(op);
        for(var entry:opts.entrySet()) {
            String type=schema.get(entry.getKey());
            if(type==null || entry.getValue()==null) throw new IllegalArgumentException("Invalid option: "+entry.getKey());
            switch(type) {
                case "number","integer" -> {
                    if(!(entry.getValue() instanceof Number n) || !Float.isFinite(n.floatValue()) ||
                            type.equals("integer") && n.doubleValue()!=n.intValue()) throw new IllegalArgumentException("Invalid "+entry.getKey());
                }
                case "boolean" -> {if(!(entry.getValue() instanceof Boolean)) throw new IllegalArgumentException("Expected boolean");}
                case "vector3" -> SceneTools.vector(entry.getValue());
                case "number[]" -> {if(!(entry.getValue() instanceof List<?>)) throw new IllegalArgumentException("Expected reduction values");}
                default -> { if(!(entry.getValue() instanceof String s) || s.isBlank() || type.contains("|") && !Arrays.asList(type.split("\\|")).contains(s)) throw new IllegalArgumentException("Invalid "+entry.getKey()); }
            }
        }
    }

    private static Prepared prepareProduct(SceneApplication app,SceneRequest scene,Spatial owner,Function<Spatial,String> id,
            String op,Map<String,Object> opts) throws Exception {
        var provider=ProcessorRegistry.loaded().get(ProcessorRegistry.providers.getOrDefault(op,""));
        if(!op.equals("terrainProperties") && provider==null) throw new IllegalStateException("SDK provider is unavailable for "+op);
        boolean snapshot=Set.of("lod","tangents","atlas","optimize","navigation","entropy","renameTerrain").contains(op);
        var alphas=op.equals("renameTerrain") && com.jme3.gde.terraineditor.api.TerrainEditorAccess.owns(scene.getRequester())
                ? new LinkedHashMap<String,com.jme3.texture.Texture>() : null;
        byte[] bytes=SceneTools.render(app,()->{
            SceneTools.requireActive(app,scene);
            SceneTools.requireEditableInstance(owner);
            if(owner instanceof AssetLinkNode) throw new IllegalArgumentException("Select a local scene object");
            if(Set.of("optimize","atlas").contains(op)) owner.depthFirstTraversal(s->{
                if(s instanceof AssetLinkNode || s.getNumControls()!=0 && s!=owner) throw new IllegalArgumentException("Batch static, local geometry only");
            });
            if(alphas!=null) TerrainProcessing.snapshotAlphas((TerrainQuad)owner,alphas);
            return snapshot ? encode(owner) : new byte[0];
        });
        var manager=scene.getManager();
        var files=new ProcessingAssets(manager);
        Spatial copy=null;
        if(snapshot) {
            var importer=new BinaryImporter(); importer.setAssetManager(manager);
            copy=(Spatial)importer.load(bytes);
            copy.setLocalTransform(new Transform());
            copy.updateGeometricState();
        }
        var product=switch(op) {
            case "lod","tangents" -> new Product(null,null,mesh(op,copy,opts),null);
            case "optimize","atlas" -> new Product(null,batch(op,copy,scene,opts,files),null,null);
            case "sky","terrain" -> new Product(TerrainProcessing.create(op,manager,opts,files),null,null,null);
            case "navigation" -> {
                var settings=new LinkedHashMap<>(opts);
                String name=(String)settings.remove("name");
                if(!(copy instanceof Node n) || !(provider instanceof NavigationMeshBuilder builder)) throw new IllegalArgumentException("Select a node and install the matching navigation module");
                TerrainProcessing.validateNavigation(n,settings);
                var nav=builder.buildNavigation(n,manager,settings);
                if(nav==null || nav.getTriangleCount()==0) throw new IllegalArgumentException("No traversable surface for these parameters");
                nav.setName(name==null?"NavMesh":name);
                yield new Product(nav,null,null,null);
            }
            case "entropy" -> {
                if(!(copy instanceof TerrainQuad q)) throw new IllegalArgumentException("Select a TerrainQuad");
                q.generateEntropy(null);
                yield new Product(null,null,null,patches(q).stream().map(TerrainPatch::copyLodEntropies).toList());
            }
            case "renameTerrain" -> new Product(TerrainProcessing.renamed(copy,opts,files,alphas),null,null,null);
            default -> new Product(null,null,null,null);
        };
        return SceneTools.render(app,()->{
            Runnable verify=()->{
                SceneTools.requireActive(app,scene);
                if(alphas!=null) TerrainProcessing.verifyAlphas((TerrainQuad)owner,alphas);
                if(owner!=scene.getRootNode() && !owner.hasAncestor((Node)scene.getRootNode()) ||
                        snapshot && !Arrays.equals(bytes,encode(owner))) throw new IllegalStateException("Object changed during processing");
            };
            verify.run();
            String key=id.apply(owner);
            var result=new LinkedHashMap<String,Object>();
            result.put("id",key); result.put("operation",op); result.put("outputs",List.copyOf(files.outputs()));
            var edit=change(op,key,owner,opts,product,result,id);
            return new Prepared(new SceneTools.Change(key,edit.parents(),()->files.publish(edit.redo(),alphas!=null),edit.undo(),true,null,null,result),verify);
        });
    }

    private static SceneTools.Change change(String op,String key,Spatial owner,Map<String,Object> opts,Product p,
            Map<String,Object> result,Function<Spatial,String> id) {
        Runnable apply,undo;
        if(p.mesh!=null) {
            var geom=(Geometry)owner;
            Mesh old=geom.getMesh(); int level=geom.getLodLevel();
            result.put("before",meshInfo(old)); result.put("after",meshInfo(p.mesh));
            apply=()->{geom.setMesh(p.mesh); if(p.mesh.getNumLodLevels()>0) geom.setLodLevel(0); geom.updateModelBound();};
            undo=()->{geom.setMesh(old); if(old.getNumLodLevels()>0) geom.setLodLevel(level); geom.updateModelBound();};
        } else if(p.children!=null) {
            var node=(Node)owner;
            var old=List.copyOf(node.getChildren());
            result.put("replaced",old.stream().map(id).toList()); result.put("resultTriangles",p.children.stream().mapToInt(Spatial::getTriangleCount).sum());
            apply=()->replace(node,p.children); undo=()->replace(node,old);
        } else if(op.equals("renameTerrain") || op.equals("terrainProperties"))
            return TerrainProcessing.change(op,key,owner,opts,p.object,result);
        else if(p.entropies!=null) {
            var patches=patches((TerrainQuad)owner);
            var old=patches.stream().map(TerrainPatch::copyLodEntropies).toList();
            result.put("patches",patches.size());
            apply=()->setEntropy(patches,p.entropies); undo=()->setEntropy(patches,old);
        } else {
            if(!(owner instanceof Node node)) throw new IllegalArgumentException("Choose a parent Node");
            if(node.getChild(p.object.getName())!=null) throw new IllegalArgumentException("A child with the output name already exists");
            result.put("created",id.apply(p.object)); result.put("name",p.object.getName()); result.put("triangles",p.object.getTriangleCount());
            apply=()->node.attachChild(p.object); undo=p.object::removeFromParent;
        }
        return new SceneTools.Change(key,List.of(owner),apply,undo,true);
    }
    private static void replace(Node n,List<Spatial> children) { n.detachAllChildren(); children.forEach(n::attachChild); }
    static List<TerrainPatch> patches(TerrainQuad q) {
        var list=new ArrayList<TerrainPatch>();
        q.depthFirstTraversal(s->{if(s instanceof TerrainPatch patch) list.add(patch);}); return list;
    }
    private static void setEntropy(List<TerrainPatch> patches,List<float[]> values) {
        for(int i=0;i<patches.size();i++) patches.get(i).restoreLodEntropies(values.get(i));
    }

    private static Mesh mesh(String op,Spatial s,Map<String,Object> opts) {
        if(!(s instanceof Geometry g) || s instanceof TerrainPatch) throw new IllegalArgumentException("Select a geometry");
        Mesh mesh=g.getMesh();
        if(mesh==null || mesh.getMode()!=Mesh.Mode.Triangles || mesh.getTriangleCount()==0 || mesh.getBuffer(VertexBuffer.Type.Position)==null)
            throw new IllegalArgumentException("Expected a nonempty triangle mesh");
        if(op.equals("tangents")) {
            if(mesh.getBuffer(VertexBuffer.Type.Normal)==null || mesh.getBuffer(VertexBuffer.Type.TexCoord)==null) throw new IllegalArgumentException("Tangents require UVs and normals");
            MikktspaceTangentGenerator.generate(g);
            if(mesh.getBuffer(VertexBuffer.Type.Tangent)==null) throw new IllegalStateException("No tangent buffer generated");
        } else {
            if(!(opts.get("values") instanceof List<?> list) || list.size()>16) throw new IllegalArgumentException("Supply up to 16 reduction values; [] clears LODs");
            var method=LodGenerator.TriangleReductionMethod.valueOf((String)opts.getOrDefault("method","PROPORTIONAL"));
            float[] values=new float[list.size()];
            for(int i=0;i<values.length;i++) {
                values[i]=SceneMedia.number("reduction",list.get(i),0,method==LodGenerator.TriangleReductionMethod.CONSTANT?mesh.getTriangleCount():1);
                if(i>0 && values[i]<values[i-1] || method==LodGenerator.TriangleReductionMethod.CONSTANT && values[i]!=(int)values[i]) throw new IllegalArgumentException("Invalid ordered LOD values");
            }
            if(values.length==0) mesh.setLodLevels(null); else new LodGenerator(g).bakeLods(method,values);
        }
        return mesh;
    }

    private static List<Spatial> batch(String op,Spatial s,SceneRequest scene,Map<String,Object> opts,ProcessingAssets files) throws IOException {
        if(!(s instanceof Node n) || n.getTriangleCount()==0) throw new IllegalArgumentException("Select a node containing static geometry");
        if(op.equals("optimize")) {
            GeometryBatchFactory.optimize(n); return List.copyOf(n.getChildren());
        }
        int size=((Number)opts.getOrDefault("size",512)).intValue();
        if(Integer.bitCount(size)!=1 || size<256 || size>16384 || 32L*size*size>Runtime.getRuntime().maxMemory()/2) throw new IllegalArgumentException("Unsupported atlas size for available heap");
        n.depthFirstTraversal(spatial->{
            if(spatial instanceof Geometry geometry && (geometry.getMesh().getMode()!=Mesh.Mode.Triangles ||
                    geometry.getMesh().getBuffer(VertexBuffer.Type.TexCoord)==null || geometry.getMaterial()==null ||
                    geometry.getMaterial().getTextureParam("DiffuseMap")==null && geometry.getMaterial().getTextureParam("ColorMap")==null))
                throw new IllegalArgumentException("Atlas inputs require triangles, UVs and a diffuse texture on every geometry");
        });
        var atlas=TextureAtlas.makeAtlasBatch(n,scene.getManager(),size);
        if(atlas==null) throw new IllegalArgumentException("Textures cannot be packed into the atlas");
        atlas.setName(n.getName()+" - batched");
        TerrainProcessing.atlasTextures(atlas,opts,files);
        return List.of(atlas);
    }

    static Map<String,Object> meshInfo(Mesh mesh) {
        var levels=new ArrayList<Integer>();
        for(int i=0;i<mesh.getNumLodLevels();i++) levels.add(mesh.getLodLevel(i).getData().limit()/3);
        return Map.of("vertices",mesh.getVertexCount(),"triangles",mesh.getTriangleCount(),"trianglesByLevel",levels,
                "buffers",mesh.getBufferList().stream().map(v->v.getBufferType().name()).toList());
    }
    static void inspect(Spatial owner,Map<String,Object> result) {
        if(owner instanceof Geometry g && g.getMesh()!=null) {
            result.put("meshProcessing",meshInfo(g.getMesh()));
            result.put("vertexArrayId",g.getMesh().getId());
        }
        if(owner instanceof TerrainQuad q) TerrainProcessing.inspect(q,result,patches(q));
    }
}
