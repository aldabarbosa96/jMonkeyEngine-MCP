package qa;

import com.jme3.export.binary.BinaryExporter;
import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.light.AmbientLight;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.scene.*;
import com.jme3.scene.shape.Sphere;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static qa.Probe.*;

final class ProcessingProbe {
    static Map<?,?> process(McpSyncClient client,Object id,String op,String phase,Map<String,Object> options) throws Exception {
        return call(client,"process_scene",Map.of("id",id,"operation",op,"phase",phase,"options",options));
    }
    static Object find(Map<?,?> tree,String name) {
        if(name.equals(tree.get("name"))) return tree.get("id");
        if(tree.get("children") instanceof List<?> list) for(var item:list) {
            var id=find((Map<?,?>)item,name); if(id!=null)return id;
        }
        return null;
    }
    static Map<?,?> props(McpSyncClient c,Object id,String key) throws Exception {
        return (Map<?,?>)call(c,"get_object_properties",Map.of("id",id)).get(key);
    }
    static Map<?,?> tree(McpSyncClient c) throws Exception {return call(c,"get_scene_tree",Map.of());}
    static void undo(McpSyncClient c) throws Exception {call(c,"undo_scene",Map.of());}
    static void redo(McpSyncClient c) throws Exception {call(c,"redo_scene",Map.of());}
    static void rejected(McpSyncClient c,Object id,String op,Map<String,Object> opts) throws Exception {
        check(ConstructionProbe.rejected(c,"process_scene",Map.of("id",id,"operation",op,"phase","apply","options",opts)),"Reject "+op);
    }
    static void run(McpSyncClient c,SceneApplication app,ProjectAssetManager manager,Path folder,PrintWriter log) throws Exception {
        var ide=org.netbeans.api.project.ui.OpenProjects.getDefault();
        ide.open(new org.netbeans.api.project.Project[]{manager.getProject()},false);
        ide.openProjects().get(15,java.util.concurrent.TimeUnit.SECONDS);
        String project=manager.getAssetFolder().getPath();
        call(c,"create_scene",Map.of("project",project,"asset","Processing.j3o","onModified","save"));
        var registry=call(c,"list_scene_processors",Map.of());
        var providers=(List<?>)registry.get("providers");
        boolean navigation=!Boolean.getBoolean("jme.qa.noNavigation");
        check(providers.stream().noneMatch(r->((Map<?,?>)r).containsKey("requiresAdapter")),"All distributed providers mapped: "+providers);
        check(providers.stream().anyMatch(r->"navigation".equals(((Map<?,?>)r).get("operation")))==navigation,"Optional module profile");
        var expected=new TreeSet<>(List.of("AtlasBatchGeometry","GenerateLODTool","GenerateTangentsTool","OptimizeGeometry",
                "NewGeometryBoxAction","NewGeometryCylinderAction","NewGeometryLineAction","NewGeometryQuadAction",
                "NewGeometrySphereAction","NewGeometryWireBoxAction","NewGeometryWireSphereAction","NewCharacterAction",
                "NewCustomControlWizardAction","NewMotionEventAction","NewRigidBodyAction","AddTerrainAction",
                "AddSkyboxAction","RenameTerrainAction","GenerateTerrainEntropiesAction"));
        if(navigation) expected.add("NewNavMeshWizardAction");
        var discovered=new TreeSet<String>();
        for(Object item:providers) {
            var name=(String)((Map<?,?>)item).get("provider"); discovered.add(name.substring(name.lastIndexOf('.')+1));
        }
        check(discovered.equals(expected),"Installed SDK provider inventory: "+discovered);
        var menu=(List<?>)registry.get("contextMenu");
        check(!menu.isEmpty() && menu.stream().noneMatch(r->Boolean.TRUE.equals(((Map<?,?>)r).get("requiresAdapter"))),"Root menu adapters "+menu);
        var shortcuts=(List<?>)registry.get("cameraShortcuts");
        check(shortcuts.size()>=7,"Native camera shortcuts "+shortcuts);
        for(String key:List.of("composerControls","viewerControls")) {
            var controls=(List<?>)registry.get(key);
            check(!controls.isEmpty() && controls.stream().noneMatch(r->"requiresAdapter".equals(((Map<?,?>)r).get("tool"))),"Toolbar parity "+controls);
        }
        log.println("Processing providers "+providers);
        Node models=new Node("Textured models");
        var mesh=new Sphere(12,16,1);
        for(int i=0;i<2;i++) {
            String texture="Surface"+i+".png";
            var image=new BufferedImage(16,16,BufferedImage.TYPE_INT_RGB);
            for(int y=0;y<16;y++)for(int x=0;x<16;x++) image.setRGB(x,y,i==0?0xff0000:0x00ff00);
            try(var out=manager.getAssetFolder().createData(texture).getOutputStream()){ImageIO.write(image,"png",out);}
            var material=new Material(manager,"Common/MatDefs/Light/Lighting.j3md");
            material.setTexture("DiffuseMap",manager.loadTexture(texture));
            var geometry=new Geometry("Surface"+i,mesh);geometry.setMaterial(material);
            geometry.setLocalTranslation(i*3-1.5f,0,0);models.attachChild(geometry);
        }
        try(var out=manager.getAssetFolder().createData("ProcessingInput.j3o").getOutputStream()){BinaryExporter.getInstance().save(models,out);}
        Object group=call(c,"add_model",Map.of("asset","ProcessingInput.j3o")).get("id");
        Object root=tree(c).get("id"), first=find(tree(c),"Surface0"),second=find(tree(c),"Surface1");
        call(c,"add_light",Map.of("id",root,"name","Studio","type","ambient","color",List.of(1,1,1)));
        for(String op:List.of("lod","tangents","atlas","optimize","terrain","sky","navigation","entropy","renameTerrain")) process(c,root,op,"cancel",Map.of());
        var original=props(c,first,"meshProcessing");
        process(c,first,"lod","plan",Map.of("values",List.of(.4,.7)));
        check(original.equals(props(c,first,"meshProcessing")),"LOD plan is read-only");
        process(c,first,"lod","apply",Map.of("values",List.of(.4,.7)));
        var lod=(List<?>)props(c,first,"meshProcessing").get("trianglesByLevel");
        check(lod.size()==3 && ((Number)lod.getLast()).intValue()<((Number)lod.getFirst()).intValue(),"LOD reduction");
        check(original.equals(props(c,second,"meshProcessing")),"Shared mesh unchanged");
        undo(c); check(original.equals(props(c,first,"meshProcessing")),"Exact mesh undo"); redo(c);
        process(c,first,"tangents","apply",Map.of());
        check(((List<?>)props(c,first,"meshProcessing").get("buffers")).contains("Tangent"),"Generated tangent buffer");
        var line=call(c,"create_primitive",Map.of("name","Test line","shape","line","start",List.of(0,0,0),"end",List.of(1,0,0))).get("id");
        rejected(c,line,"tangents",Map.of());
        call(c,"save_scene",Map.of());
        reopen(c,project);
        group=find(tree(c),"Textured models"); first=find(tree(c),"Surface0");
        check(lod.equals(props(c,first,"meshProcessing").get("trianglesByLevel")),"LOD after reopen");
        process(c,group,"optimize","apply",Map.of());undo(c);
        check(first.equals(find(tree(c),"Surface0")),"Optimization undo restores original object identity");
        call(c,"set_viewport_camera",Map.of("position",List.of(0,0,8),"lookAt",List.of(0,0,0),"fov",55,"projection","perspective"));
        var before=colors(c);
        var opts=Map.<String,Object>of("size",256,"destination","Generated/Batch");
        var plan=process(c,group,"atlas","plan",opts);
        check(((List<?>)plan.get("replaced")).size()==2 && !Files.exists(folder.resolve("Generated/Batch-DiffuseMap.png")),"Atlas plan lists exact targets");
        process(c,group,"atlas","apply",opts);
        check(Files.size(folder.resolve("Generated/Batch-DiffuseMap.png"))>0,"Published atlas");
        var after=colors(c);
        for(int i=0;i<2;i++)check(before[i]>30 && Math.abs(before[i]-after[i])<before[i]*.35,"Textured batch viewport colour "+i+" counts "+Arrays.toString(before)+" -> "+Arrays.toString(after));
        undo(c); rejected(c,group,"atlas",opts);redo(c);
        call(c,"save_scene",Map.of());reopen(c,project);
        Object batched=find(tree(c),"Textured models - batched");
        check(batched!=null && ((List<?>)props(c,batched,"meshProcessing").get("buffers")).contains("TexCoord"),"Atlas UVs reloaded");
        var saved=colors(c);check(saved[0]>30 && saved[1]>30,"Atlas material renders from disk");
        log.println("PASS mesh sharing, tangents, LODs, optimization, atlas colour/UVs, history, collision and persistence");
        root=tree(c).get("id");
        var heights=new BufferedImage(33,33,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<33;y++)for(int x=0;x<33;x++) heights.setRGB(x,y,(x+y)*0x010101);
        try(var out=manager.getAssetFolder().createData("Elevation.png").getOutputStream()){ImageIO.write(heights,"png",out);}
        var terr=Map.<String,Object>of("name","Hills","size",33,"patchSize",17,"alphaSize",32,"heightMap","Elevation.png","heightScale",.25,"texture","Surface0.png");
        var terrainPlan=process(c,root,"terrain","plan",terr);
        process(c,root,"terrain","cancel",terr);
        for(Object path:(List<?>)terrainPlan.get("outputs")) check(Files.notExists(folder.resolve(path.toString())),"Cancelled terrain outputs");
        check(find(tree(c),"Hills")==null,"Cancelled terrain leaves scene unchanged");
        Object terrain=process(c,root,"terrain","apply",terr).get("created");
        var originalHeights=heights(app,"Hills");
        boolean varied=false;
        for(float h:originalHeights) if(h!=originalHeights[0]) varied=true;
        check(varied,"Non-flat height image");
        process(c,terrain,"terrainProperties","apply",Map.of("multiplier",3.5,"enabled",false));
        var terrainBefore=props(c,terrain,"terrain");
        process(c,terrain,"entropy","apply",Map.of());
        var terrainAfter=props(c,terrain,"terrain");
        check(terrainAfter.get("patches").equals(terrainAfter.get("cachedEntropyPatches")),"All patches have entropy");
        undo(c);check(terrainBefore.equals(props(c,terrain,"terrain")),"Undo entropy caches");redo(c);
        process(c,terrain,"renameTerrain","apply",Map.of("name","Ridge"));
        var renamed=props(c,terrain,"terrain");
        check(renamed.get("alphaMaps").toString().contains("Ridge-alphablend"),"Renamed texture references");
        undo(c);check(terrainAfter.equals(props(c,terrain,"terrain")),"Undo terrain rename");redo(c);
        process(c,root,"sky","apply",Map.of("name","Sky","texture","Surface0.png","mode","SphereMap"));
        var faces=new LinkedHashMap<String,Object>();
        faces.put("name","Cube sky");
        for(String face:List.of("west","east","north","south","top","bottom")) faces.put(face,"Surface0.png");
        process(c,root,"sky","plan",faces);
        process(c,root,"sky","cancel",faces);
        check(find(tree(c),"Cube sky")==null,"Cancelling sky leaves scene unchanged");
        process(c,root,"sky","apply",faces);
        process(c,root,"terrain","apply",Map.of("name","Generated hills","size",33,"patchSize",17,"alphaSize",32,"hills",5,"seed",123));
        var generated=heights(app,"Generated hills");
        var grid=new com.jme3.terrain.geomipmap.TerrainGrid("Tiled",17,33,
                new com.jme3.terrain.geomipmap.grid.AssetTileLoader(manager,"Tiles","Tile"));
        try(var out=manager.getAssetFolder().createData("Grid.j3o").getOutputStream()){BinaryExporter.getInstance().save(grid,out);}
        Object gridId=call(c,"add_model",Map.of("asset","Grid.j3o")).get("id");
        check(call(c,"get_property_sheet",Map.of("id",gridId)).get("nodeType").toString().endsWith("JmeTerrainGrid"),"TerrainGrid sheet");
        process(c,gridId,"terrainProperties","apply",Map.of("quadrant",2));
        check(((Number)props(c,gridId,"terrain").get("quadrant")).intValue()==2,"TerrainGrid property");
        var sheet=call(c,"get_property_sheet",Map.of("id",terrain));
        var nodes=(List<?>)sheet.get("children");
        int controlIndex=-1;
        for(int i=0;i<nodes.size();i++) if(nodes.get(i).toString().contains("TerrainLodControl")) controlIndex=i;
        check(controlIndex>=0,"Native LOD control child "+nodes);
        var controlSheet=call(c,"get_property_sheet",Map.of("id",terrain,"path",List.of(controlIndex)));
        check(controlSheet.toString().contains("DistanceLodCalculator"),"Terrain LOD calculator child");
        var calculator=call(c,"get_property_sheet",Map.of("id",terrain,"path",List.of(controlIndex,0)));
        check(calculator.toString().contains("Multiplier"),"Native distance multiplier sheet");
        Object floor=call(c,"create_node",Map.of("name","Walkable")).get("id");
        call(c,"create_primitive",Map.of("name","Walkable floor","parent",floor,"shape","box","extents",List.of(20,.3,20)));
        if(navigation) {
            var flat=process(c,floor,"terrain","apply",Map.of("name","Navigation terrain","size",33,"patchSize",17,"alphaSize",16)).get("created");
            call(c,"transform_object",Map.of("id",flat,"translation",List.of(48,0,0)));
            rejected(c,floor,"navigation",Map.of("cellSize",0.00001));
            process(c,floor,"navigation","plan",Map.of());
            process(c,floor,"navigation","cancel",Map.of());
            check(find(tree(c),"NavMesh")==null,"Cancelling navigation leaves scene unchanged");
            process(c,floor,"navigation","apply",Map.of("cellSize",.8,"minTraversableHeight",2,"maxTraversableStep",1));
            check(((Number)props(c,find(tree(c),"NavMesh"),"meshProcessing").get("triangles")).intValue()>0,"Navigable mesh");
            var document=edt(app::getCurrentSceneRequest);
            check(app.enqueue(()->{
                Geometry nav=(Geometry)((Node)document.getRootNode()).getChild("NavMesh");
                var bounds=(com.jme3.bounding.BoundingBox)nav.getMesh().getBound();
                log.println("Navigation mesh bounds "+bounds+" from "+((Node)nav.getParent()).getChildren());
                return bounds.getCenter().x+bounds.getXExtent()>50 && bounds.getCenter().x-bounds.getXExtent()<0;
            }).get(),"Navigation includes translated terrain and regular geometry");
        } else rejected(c,floor,"navigation",Map.of());
        call(c,"save_scene",Map.of());reopen(c,project);
        terrain=find(tree(c),"Ridge");
        check(props(c,terrain,"terrain").equals(renamed),"Terrain properties and maps persist");
        check(find(tree(c),"Sky")!=null && (find(tree(c),"NavMesh")!=null)==navigation,"Sky and optional navmesh after reopen");
        check(Arrays.equals(originalHeights,heights(app,"Ridge")),"All heights persisted");
        check(Arrays.equals(generated,heights(app,"Generated hills")),"Generated heights persist");
        var scene=edt(app::getCurrentSceneRequest);
        check(app.enqueue(()->{
            var sky=(Geometry)((Node)scene.getRootNode()).getChild("Cube sky");
            var texture=sky.getMaterial().getTextureParam("Texture").getTextureValue();
            return texture.getImage()!=null && texture.getImage().getData().size()==6;
        }).get(),"Six sky faces persisted");
        rollback(manager,folder);
        log.println("PASS terrain heightmap, alpha assets, LOD properties, entropy, rename, sky, navigation="+navigation+" and file rollback");
    }
    private static float[] heights(SceneApplication app,String name)throws Exception {
        var request=edt(app::getCurrentSceneRequest);
        return app.enqueue(()->((com.jme3.terrain.geomipmap.TerrainQuad)((Node)request.getRootNode()).getChild(name))
                .getHeightMap().clone()).get(5,java.util.concurrent.TimeUnit.SECONDS);
    }
    private static void reopen(McpSyncClient c,String project)throws Exception {
        call(c,"close_scene",Map.of());call(c,"open_scene",Map.of("project",project,"asset","Processing.j3o"));
    }
    private static int[] colors(McpSyncClient c)throws Exception {
        var reply=Probe.invoke(c,new CallToolRequest("take_screenshot",Map.of()));
        var png=(ImageContent)reply.content().getFirst();
        var img=ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(png.data())));
        int[] counts=new int[2];
        for(int y=0;y<img.getHeight();y++)for(int x=0;x<img.getWidth();x++) {
            int p=img.getRGB(x,y),r=p>>16&255,g=p>>8&255,b=p&255;
            if(r>80 && g<r/2 && b<r/2) counts[0]++;
            if(g>80 && r<g/2 && b<g/2) counts[1]++;
        }
        return counts;
    }
    private static void rollback(ProjectAssetManager manager,Path folder)throws Exception {
        var cls=Class.forName("com.jme3.gde.mcp.ProcessingAssets",true,org.openide.util.Lookup.getDefault().lookup(ClassLoader.class));
        var constructor=cls.getDeclaredConstructor(ProjectAssetManager.class);constructor.setAccessible(true);
        var output=constructor.newInstance(manager);
        var add=cls.getDeclaredMethod("add",String.class,byte[].class);add.setAccessible(true);
        add.invoke(output,"Generated/first.bin",new byte[]{1});
        add.invoke(output,"Elevation.png/impossible.bin",new byte[]{2});
        var publish=cls.getDeclaredMethod("publish",Runnable.class);publish.setAccessible(true);
        try {publish.invoke(output,(Runnable)()->{throw new AssertionError("Unexpected commit");});throw new AssertionError("Expected write failure");}
        catch(java.lang.reflect.InvocationTargetException ex){check(ex.getCause() instanceof IllegalStateException,"Expected filesystem failure");}
        check(!Files.exists(folder.resolve("Generated/first.bin")) && Files.isRegularFile(folder.resolve("Elevation.png")),"Rolled back only new output");
    }
}
