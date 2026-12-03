package qa;

import com.jme3.export.binary.BinaryExporter;
import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.scene.Node;
import com.jme3.terrain.geomipmap.*;
import com.jme3.terrain.geomipmap.grid.AssetTileLoader;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import java.awt.image.BufferedImage;
import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.openide.filesystems.FileUtil;
import static qa.Probe.call;
import static qa.Probe.check;

final class TerrainDocumentProbe {
    private static void reject(McpSyncClient c,String tool,Map<String,Object> args) {
        check(Boolean.TRUE.equals(Probe.invoke(c,new CallToolRequest(tool,args)).isError()),"Expected rejection for "+tool+" "+args);
    }

    private static float height(McpSyncClient c,int x,int z) throws Exception {
        var samples=(List<?>)call(c,"sample_terrain_heights",Map.of("points",List.of(List.of(x,z)))).get("samples");
        return ((Number)((Map<?,?>)samples.getFirst()).get("height")).floatValue();
    }

    static void run(McpSyncClient c,SceneApplication app,ProjectAssetManager manager,Path root,PrintWriter log) throws Exception {
        String project=manager.getAssetFolder().getPath();
        var ide=org.netbeans.api.project.ui.OpenProjects.getDefault();
        ide.open(new org.netbeans.api.project.Project[]{manager.getProject()},false);
        ide.openProjects().get(15,java.util.concurrent.TimeUnit.SECONDS);
        if(!Files.exists(root.resolve("Soil.png"))) {
            var soil=new BufferedImage(4,4,BufferedImage.TYPE_INT_ARGB);
            ImageIO.write(soil,"png",root.resolve("Soil.png").toFile());FileUtil.refreshFor(root.resolve("Soil.png").toFile());
        }
        var active=(Map<?,?>)call(c,"list_scene_documents",Map.of()).get("active");
        call(c,"Terrain Editor".equals(active.get("editor")) ? "close_terrain" : "close_scene",Map.of());
        reject(c,"get_active_terrain",Map.of());
        var flat=Map.<String,Object>of("mode","flat","asset","Plateau.j3o","name","Plateau","project",project,"size",33,"patchSize",17,"alphaSize",32);
        var outputs=(List<?>)call(c,"create_terrain",flat).get("outputs");
        check(outputs.size()==5 && outputs.stream().allMatch(f->Files.isRegularFile(root.resolve((String)f))),"Document and four exclusive resources");
        check(height(c,9,13)==0,"Flat grid on cold open");
        var doc=(Map<?,?>)call(c,"list_scene_documents",Map.of()).get("active");
        check("Terrain Editor".equals(doc.get("editor")) && "Plateau.j3o".equals(doc.get("asset")),"Native active document");
        reject(c,"create_terrain",flat);
        var invalid=new LinkedHashMap<>(flat);
        invalid.put("asset","Collision.j3o");invalid.put("destination","Textures/terrain-alpha/Plateau");
        reject(c,"create_terrain",invalid);
        check(!Files.exists(root.resolve("Collision.j3o")),"Asset collision leaves no document");
        invalid.put("asset","Bad.j3o");invalid.put("size",18);
        reject(c,"create_terrain",invalid);
        check(!Files.exists(root.resolve("Bad.j3o")),"Invalid grid leaves no document");
        call(c,"sculpt_terrain",Map.of("brush","raise","points",List.of(List.of(9,13)),"radius",3,"strength",1));
        reject(c,"close_terrain",Map.of());
        reject(c,"create_terrain",Map.of("asset","Dirty.j3o","mode","flat"));
        check(!Files.exists(root.resolve("Dirty.j3o")) && height(c,9,13)>0,"Dirty guard preserves work");
        call(c,"close_terrain",Map.of("onModified","discard"));
        var plateau=Map.<String,Object>of("asset","Plateau.j3o","project",project);
        call(c,"open_terrain",plateau);check(height(c,9,13)==0,"Discard reloads saved height");
        call(c,"set_terrain_layer",Map.of("layer",1,"diffuse","Soil.png"));
        call(c,"paint_terrain",Map.of("layer",1,"mode","paint","points",List.of(List.of(9,13)),"radius",5,"strength",1));
        var oldMap=root.resolve("Textures/terrain-alpha/Plateau-alphablend0.png");
        byte[] blank=Files.readAllBytes(oldMap);
        call(c,"rename_terrain",Map.of("name","Pending"));
        var pending=ImageIO.read(root.resolve("Textures/terrain-alpha/Pending-alphablend0.png").toFile());
        var pixels=pending.getRGB(0,0,pending.getWidth(),pending.getHeight(),null,0,pending.getWidth());
        check(Arrays.stream(pixels).anyMatch(pixel->(pixel&0x0000ff00)!=0) &&
                Arrays.equals(blank,Files.readAllBytes(oldMap)),"Unsaved paint copied without overwriting original");
        call(c,"undo_terrain",Map.of());
        call(c,"close_terrain",Map.of("onModified","save"));
        check(!Arrays.equals(blank,Files.readAllBytes(oldMap)),"Close/save includes alpha image");
        call(c,"open_terrain",plateau);
        var saved=alpha(app);
        call(c,"paint_terrain",Map.of("layer",1,"mode","erase","points",List.of(List.of(9,13)),"radius",5,"strength",1));
        check(!Arrays.equals(saved,alpha(app)),"Uncommitted paint changed pixels");
        call(c,"close_terrain",Map.of("onModified","discard"));call(c,"open_terrain",plateau);
        check(Arrays.equals(saved,alpha(app)),"Discarded paint stays discarded after reopening");
        call(c,"rename_terrain",Map.of("name","Summit"));
        check(Arrays.equals(Files.readAllBytes(oldMap),Files.readAllBytes(root.resolve("Textures/terrain-alpha/Summit-alphablend0.png"))),"Painted PNG copied on rename");
        call(c,"paint_terrain",Map.of("layer",1,"mode","erase","points",List.of(List.of(9,13)),"radius",5,"strength",1));
        call(c,"save_terrain",Map.of());
        call(c,"undo_terrain",Map.of());
        call(c,"undo_terrain",Map.of());
        check("Plateau".equals(call(c,"get_active_terrain",Map.of()).get("name")),"Undo rename");
        call(c,"redo_terrain",Map.of());
        check("Summit".equals(call(c,"get_active_terrain",Map.of()).get("name")) && Arrays.equals(saved,alpha(app)),"Redo rename after painting and saving its PNG");
        call(c,"set_terrain_lod",Map.of("enabled",false,"multiplier",3.5));
        call(c,"generate_terrain_entropy",Map.of());
        var info=(Map<?,?>)call(c,"get_active_terrain",Map.of()).get("terrain");
        check(info.get("patches").equals(info.get("cachedEntropyPatches")) && ((Number)info.get("patches")).intValue()>0,"Entropy for all patches");
        call(c,"undo_terrain",Map.of());call(c,"redo_terrain",Map.of());
        call(c,"add_terrain_sky",Map.of("texture","Soil.png","mode","SphereMap","name","Sky"));
        call(c,"undo_terrain",Map.of());call(c,"redo_terrain",Map.of());
        var faces=new LinkedHashMap<String,Object>();
        faces.put("name","SixFaceSky");for(String face:List.of("west","east","north","south","top","bottom"))faces.put(face,"Soil.png");
        call(c,"add_terrain_sky",faces);
        call(c,"save_terrain",Map.of());
        call(c,"open_scene",plateau);
        check(call(c,"get_scene_tree",Map.of()).toString().contains("SixFaceSky"),"Sky persisted in Scene Composer");
        reject(c,"set_terrain_lod",Map.of("multiplier",2));
        call(c,"open_terrain",plateau);
        var reopened=call(c,"get_active_terrain",Map.of());
        check("Summit".equals(reopened.get("name")) && info.equals(reopened.get("terrain")),"Rename, LOD and entropy reopened");
        var hills=new LinkedHashMap<String,Object>(Map.of("asset","HillsA.j3o","mode","hills","size",33,"patchSize",17,"alphaSize",16,"seed",41,"hills",15));
        call(c,"create_terrain",hills);
        float[] a=grid(app);hills.put("asset","HillsB.j3o");call(c,"create_terrain",hills);
        check(Arrays.equals(a,grid(app)),"Seeded hills reproducible");
        boolean varied=false;for(float f:a) if(f!=a[0]) varied=true;
        check(varied,"Non-flat hills");
        var img=new BufferedImage(33,33,BufferedImage.TYPE_INT_RGB);
        for(int z=0;z<33;z++)for(int x=0;x<33;x++)img.setRGB(x,z,(3*x+z)*0x010101);
        var elevation=root.resolve("TerrainElevation.png");
        ImageIO.write(img,"png",elevation.toFile());FileUtil.refreshFor(elevation.toFile());
        var imageOpts=new LinkedHashMap<String,Object>(Map.of("asset","Elevation.j3o","mode","heightmap","heightMap","TerrainElevation.png","size",33,"patchSize",17,"alphaSize",16,"texture","Soil.png","heightScale",0.5));
        call(c,"create_terrain",imageOpts);
        check(height(c,3,7)!=height(c,25,7),"Image-based slope");
        var source=grid(app);
        call(c,"close_terrain",Map.of());call(c,"open_terrain",Map.of("project",project,"asset","Elevation.j3o"));
        check(Arrays.equals(source,grid(app)),"Every image height reopens");
        imageOpts.put("heightScale",0.25);imageOpts.put("asset","ElevationQuarter.j3o");
        call(c,"create_terrain",imageOpts);
        var quarter=grid(app);for(int i=0;i<source.length;i++)check(Math.abs(quarter[i]*2-source[i])<0.0001,"Elevation scale");
        imageOpts.put("size",17);imageOpts.put("asset","WrongSize.j3o");
        reject(c,"create_terrain",imageOpts);
        check(!Files.exists(root.resolve("WrongSize.j3o")),"Source size rejected before publishing");

        var tiled=new TerrainGrid("Tiled",17,33,new AssetTileLoader(manager,"Tiles","Tile"));
        BinaryExporter.getInstance().save(tiled,root.resolve("Tiles.j3o").toFile());
        FileUtil.refreshFor(root.resolve("Tiles.j3o").toFile());
        call(c,"open_terrain",Map.of("project",project,"asset","Tiles.j3o"));
        check(Boolean.TRUE.equals(call(c,"get_active_terrain",Map.of()).get("tiled")),"Tiled document identified");
        reject(c,"sample_terrain_heights",Map.of("points",List.of(List.of(0,0))));
        reject(c,"generate_terrain_entropy",Map.of());reject(c,"rename_terrain",Map.of("name","WrongGrid"));
        call(c,"close_terrain",Map.of());call(c,"open_scene",Map.of("project",project,"asset","Scene.j3o"));
        log.println("PASS terrain document lifecycle, flat/seeded/image generation, dirty policies, alpha resources, native history, sky, LOD, entropy and tiled context");
    }

    static void acceptance(McpSyncClient c,SceneApplication app,ProjectAssetManager manager,Path profile,PrintWriter log) throws Exception {
        var document=Map.<String,Object>of("asset","Range.j3o","project",manager.getAssetFolder().getPath());
        var settings=new LinkedHashMap<>(document);
        settings.putAll(Map.of("mode","flat","size",513,"patchSize",65,"alphaSize",512));
        call(c,"create_terrain",settings);
        var stroke=Map.<String,Object>of("brush","raise","radius",6,"strength",0.5,"points",List.of(List.of(256,256)),
                "requestId",UUID.randomUUID().toString(),"expiresAt",System.currentTimeMillis()+120000);
        try(var other=ReliabilityProbe.connect(); var workers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var a=workers.submit(()->call(c,"sculpt_terrain",stroke));
            var b=workers.submit(()->call(other,"sculpt_terrain",stroke));
            check(a.get(30,java.util.concurrent.TimeUnit.SECONDS).equals(b.get(30,java.util.concurrent.TimeUnit.SECONDS)),"Concurrent replay");
            float raised=height(c,256,256);
            check(raised>0,"Modified center");
            call(other,"undo_terrain",Map.of());
            check(height(c,256,256)==0,"One undo reverses both deliveries");
            call(c,"redo_terrain",Map.of());
            check(height(other,256,256)==raised,"Clients share the active editor");
        }
        call(c,"sculpt_terrain",Map.of("brush","slope","radius",5,"strength",1,"reference",List.of(100,100),"end",List.of(120,100),
                "endHeightOffset",10,"points",List.of(List.of(110,100)),"precise",true));
        check(Math.abs(height(c,110,100)-5)<0.001,"Raised slope endpoint");
        call(c,"set_terrain_layer",Map.of("layer",1,"diffuse","Soil.png"));
        call(c,"paint_terrain",Map.of("layer",1,"mode","paint","points",List.of(List.of(110,100)),"radius",6,"strength",1));
        call(c,"add_terrain_sky",Map.of("name","SummitSky","mode","SphereMap","texture","Soil.png"));
        call(c,"set_terrain_lod",Map.of("multiplier",3));
        float[] before=grid(app); byte[] blend=alpha(app);
        call(c,"close_terrain",Map.of("onModified","save"));
        call(c,"open_terrain",document);
        check(before.length==513*513 && Arrays.equals(before,grid(app)) && Arrays.equals(blend,alpha(app)),"Large terrain round trip");
        log.println("PASS 513x513 terrain, concurrent clients, one undo per request, adjusted slope, painted map and persisted relief");
        if(Boolean.getBoolean("jme.qa.clients")) {
            Files.writeString(profile.resolve("clients.ready"),"terrain");
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.MINUTES.toNanos(12);
            while(!Files.exists(profile.resolve("clients.done")) && System.nanoTime()<deadline) Thread.sleep(200);
            check(Files.exists(profile.resolve("clients.done")),"Both CLI clients finished");
            call(c,"close_terrain",Map.of());call(c,"open_terrain",document);
            check(height(c,32,32)==11 && height(c,64,64)==17,"Both clients' independent saved elevations");
            log.println("PASS persisted Codex and Claude Code edits after reopen");
        }
    }

    private static byte[] alpha(SceneApplication app) throws Exception {
        return app.enqueue(()->{
            var q=(TerrainQuad)((Node)app.getCurrentSceneRequest().getRootNode()).getChild(0);
            var buffer=q.getMaterial().getTextureParam("AlphaMap").getTextureValue().getImage().getData(0).duplicate().clear();
            byte[] data=new byte[buffer.remaining()];buffer.get(data);return data;
        }).get(10,java.util.concurrent.TimeUnit.SECONDS);
    }

    private static float[] grid(SceneApplication app) throws Exception {
        return app.enqueue(()->((TerrainQuad)((Node)app.getCurrentSceneRequest().getRootNode()).getChild(0)).getHeightMap().clone())
                .get(10,java.util.concurrent.TimeUnit.SECONDS);
    }
}
