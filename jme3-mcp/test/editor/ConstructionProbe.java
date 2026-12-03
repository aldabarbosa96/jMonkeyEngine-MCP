package qa;

import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.scene.*;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static qa.Probe.*;

final class ConstructionProbe {
    static boolean rejected(McpSyncClient c,String tool,Map<String,Object> args) {
        return Boolean.TRUE.equals(Probe.invoke(c,new CallToolRequest(tool,args)).isError());
    }
    static void run(McpSyncClient c,SceneApplication app,ProjectAssetManager manager,Path folder,PrintWriter report) throws Exception {
        var catalog=c.listTools().tools().stream().map(t -> t.name()).toList();
        check(catalog.containsAll(List.of("create_primitive","list_scene_documents","open_scene","create_scene","save_scene_as",
                "close_scene","get_scene_history","undo_scene","redo_scene","set_scene_selection","scene_batch","transform_objects",
                "pick_scene_object","frame_object","navigate_viewport","get_viewer_display","set_viewer_display")),
                "Construction tools published over Streamable HTTP");
        report.println("MCP tools discovered: "+catalog.size());
        String project=manager.getAssetFolder().getPath();
        var ide=org.netbeans.api.project.ui.OpenProjects.getDefault();
        ide.open(new org.netbeans.api.project.Project[]{manager.getProject()},false);
        ide.openProjects().get(15,TimeUnit.SECONDS);
        byte[] original=Files.readAllBytes(folder.resolve("Scene.j3o"));
        check(!((List<?>)call(c,"list_scene_documents",Map.of()).get("projects")).isEmpty(),"Project discovery");
        call(c,"create_scene",Map.of("project",project,"asset","Shapes.j3o"));
        byte[] empty=Files.readAllBytes(folder.resolve("Shapes.j3o"));
        Object group=call(c,"create_node",Map.of("name","Nested")).get("id");
        call(c,"transform_object",Map.of("id",group,"translation",List.of(10,0,0),"scale",List.of(2,2,2),
                "rotation",List.of(0,0,Math.PI/2)));
        var shapes=List.of("box","sphere","cylinder","quad","line","wireBox","wireSphere");
        var params=List.of(Map.of("extents",List.of(1,2,3)),Map.of("radius",2,"zSamples",8,"radialSamples",12,"interior",true),
                Map.of("height",3,"radius",.75,"closed",true),Map.of("width",4,"height",2,"centered",true,"flipCoords",true),
                Map.of("start",List.of(1,0,0),"end",List.of(3,0,0)),Map.of("extents",List.of(2,1,1)),Map.of("radius",3));
        var ids=new ArrayList<Object>();
        for (int i=0;i<shapes.size();i++) {
            var a=new HashMap<String,Object>(params.get(i));
            a.put("name","Shape"); a.put("shape",shapes.get(i)); a.put("parent",group); a.put("color",List.of(.2,.3,.4,1));
            ids.add(call(c,"create_primitive",a).get("id"));
        }
        check(rejected(c,"create_primitive",Map.of("name","Bad","shape","sphere","width",4)),"Reject incompatible primitive property");
        check(rejected(c,"close_scene",Map.of("onModified","cancel")),"Cancel closing a dirty document");
        check(rejected(c,"open_scene",Map.of("asset","../Scene.j3o")),"Reject outside path");
        call(c,"set_scene_selection",Map.of("ids",ids.subList(0,2)));
        check(((List<?>)call(c,"get_selection",Map.of()).get("ids")).size()==2,"Multiple selection");
        call(c,"set_scene_selection",Map.of("mode","remove","ids",List.of(ids.get(1))));
        call(c,"set_scene_selection",Map.of("mode","add","ids",List.of(ids.get(2))));
        call(c,"set_scene_selection",Map.of("mode","clear"));
        check(((List<?>)call(c,"get_selection",Map.of()).get("ids")).isEmpty(),"Selection cleared");
        var motion=new HashMap<String,Object>(Map.of("ids",ids.subList(0,2),"operation","translate",
                "axes","x","space","global","delta",List.of(4,5,0)));
        call(c,"set_viewport_options",Map.of("snapGrid",false,"snapScene",false));
        motion.put("preview",true);
        var preview=call(c,"transform_objects",motion);
        check(((List<?>)preview.get("objects")).size()==2,"Preview returns both proposed transforms");
        check(List.of(10.0,0.0,0.0).equals(call(c,"get_object_properties",Map.of("id",ids.getFirst())).get("worldTranslation")),"Cancelled delta");
        motion.put("preview",false);
        call(c,"transform_objects",motion);
        var world=(List<?>)call(c,"get_object_properties",Map.of("id",ids.getFirst())).get("worldTranslation");
        check(Math.abs(((Number)world.getFirst()).doubleValue()-14)<.001,"World move under rotated scaled parent");
        call(c,"undo_scene",Map.of());
        call(c,"redo_scene",Map.of());
        call(c,"select_object",Map.of("id",ids.getFirst()));
        call(c,"set_scene_cursor",Map.of("position",List.of(16,0,0)));
        var editor=(com.jme3.gde.scenecomposer.SceneComposerTopComponent)edt(app::getCurrentSceneRequest).getRequester();
        edt(() -> {
            var button=findButton(editor,"Move selected item to cursor");
            check(button!=null,"Native move-to-cursor button");
            button.doClick(0);
            return null;
        });
        check(Math.abs(worldX(c,ids.getFirst())-16)<.001,"Native toolbar edit under transformed parent");
        call(c,"undo_scene",Map.of());
        check(Math.abs(worldX(c,ids.getFirst())-14)<.001,"MCP undoes manual edit");
        call(c,"transform_objects",Map.of("ids",List.of(ids.getFirst()),"operation","toCursor"));
        check(Math.abs(worldX(c,ids.getFirst())-16)<.001,"MCP matches native cursor placement");
        check(Boolean.FALSE.equals(call(c,"get_scene_history",Map.of()).get("canRedo")),"New edit drops redo branch");
        call(c,"undo_scene",Map.of());
        call(c,"set_viewport_options",Map.of("snapGrid",true));
        call(c,"transform_objects",Map.of("ids",List.of(ids.get(1)),"operation","rotate","space","local","axes","z","delta",List.of(0,0,1.57)));
        call(c,"transform_objects",Map.of("ids",List.of(ids.get(1)),"operation","scale","space","local","axes","xy","delta",List.of(2,2,1)));
        call(c,"set_viewport_options",Map.of("snapGrid",false));
        call(c,"scene_batch",Map.of("ids",ids.subList(0,2),"action","cut"));
        call(c,"undo_scene",Map.of());
        call(c,"scene_batch",Map.of("ids",ids.subList(0,2),"action","move","parent",group,"index",3));
        var groupRow=(Map<?,?>)((List<?>)call(c,"get_scene_tree",Map.of()).get("children")).getFirst();
        check(ids.get(0).equals(((Map<?,?>)((List<?>)groupRow.get("children")).get(3)).get("id")),"Final batch sibling index");
        call(c,"undo_scene",Map.of());
        check(rejected(c,"scene_batch",Map.of("ids",List.of(group),"action","move","parent",group)),"Reject cyclic batch");
        call(c,"scene_batch",Map.of("ids",List.of(group,ids.get(0)),"action","duplicate"));
        call(c,"undo_scene",Map.of());
        Object floor=call(c,"create_primitive",Map.of("shape","box","name","Snap floor")).get("id");
        Object marker=call(c,"create_node",Map.of("name","Drop point")).get("id");
        call(c,"transform_object",Map.of("id",floor,"translation",List.of(100,0,0)));
        call(c,"transform_object",Map.of("id",marker,"translation",List.of(100,5,0)));
        call(c,"set_viewport_options",Map.of("snapScene",true));
        call(c,"transform_objects",Map.of("ids",List.of(marker),"operation","translate","space","global","delta",List.of(.1,0,0)));
        var dropped=(List<?>)call(c,"get_object_properties",Map.of("id",marker)).get("worldTranslation");
        check(Math.abs(((Number)dropped.get(1)).doubleValue()-.5)<.001,"Snap to scene hits floor surface");
        call(c,"set_viewport_options",Map.of("snapScene",false));
        call(c,"scene_batch",Map.of("ids",List.of(marker,floor),"action","delete"));
        call(c,"save_scene_as",Map.of("asset","Archive.j3o"));
        check(Arrays.equals(empty,Files.readAllBytes(folder.resolve("Shapes.j3o"))),"Save as preserves source");
        check(rejected(c,"save_scene_as",Map.of("asset","Shapes.j3o")),"Reject overwrite");
        check(rejected(c,"undo_scene",Map.of("root",group)),"Stale ID refused");
        var req=edt(app::getCurrentSceneRequest);
        check(app.enqueue(() -> {
            var parent=(Node)((Node)req.getRootNode()).getChild("Nested");
            var meshes=parent.getChildren().stream().map(s -> ((Geometry)s).getMesh().getClass().getSimpleName()).toList();
            var box=(Geometry)parent.getChild(0);
            return meshes.equals(List.of("Box","Sphere","Cylinder","CenterQuad","Line","WireBox","WireSphere"))
                    && ((com.jme3.scene.shape.Box)box.getMesh()).getZExtent()==3
                    && ((com.jme3.scene.shape.Sphere)((Geometry)parent.getChild(1)).getMesh()).getZSamples()==8
                    && box.getMaterial().getParam("Color")!=null && box.getWorldBound()!=null;
        }).get(5,TimeUnit.SECONDS),"Reopened native meshes, dimensions, samples, bounds and material");
        call(c,"scene_batch",Map.of("action","paste"));
        var roots=(List<?>)call(c,"get_scene_tree",Map.of()).get("children");
        check(roots.size()==3,"Paste across documents");
        var first=((Map<?,?>)roots.get(1)).get("id");
        var originalSettings=call(c,"get_viewer_display",Map.of());
        for (String key:List.of("cameraLight","stats","wireframe","normals","filters","pbrSky")) {
            boolean initial=(boolean)originalSettings.get(key);
            check(Boolean.valueOf(!initial).equals(call(c,"set_viewer_display",Map.of(key,!initial)).get(key)),"Native display "+key);
            call(c,"set_viewer_display",Map.of(key,initial));
        }
        for (String projection:List.of("perspective","orthographic")) {
            call(c,"set_viewport_camera",Map.of("projection",projection));
            call(c,"frame_object",Map.of("id",first));
            int[] size=app.enqueue(() -> new int[]{app.getCamera().getWidth(),app.getCamera().getHeight()}).get(5,TimeUnit.SECONDS);
            check(Boolean.TRUE.equals(call(c,"pick_scene_object",Map.of("x",size[0]/2,"y",size[1]/2)).get("hit")),"Pick in "+projection);
            call(c,"navigate_viewport",Map.of("motion","orbit","delta",List.of(.2,.1,0)));
            call(c,"navigate_viewport",Map.of("motion","zoom","factor",1.25));
            call(c,"navigate_viewport",Map.of("motion","pan","delta",List.of(500,500,0)));
            check(Boolean.FALSE.equals(call(c,"pick_scene_object",Map.of("x",size[0]/2,"y",size[1]/2)).get("hit")),"Empty screen pick");
        }
        call(c,"close_scene",Map.of("onModified","save"));
        call(c,"open_scene",Map.of("project",project,"asset","Archive.j3o"));
        check(((List<?>)call(c,"get_scene_tree",Map.of()).get("children")).size()==3,"Close with save persists paste");
        call(c,"create_node",Map.of("name","Discard me"));
        call(c,"open_scene",Map.of("asset","Scene.j3o","onModified","discard"));
        check(Arrays.equals(original,Files.readAllBytes(folder.resolve("Scene.j3o"))),"Other document unchanged");
        testProjects(c,app,manager,folder);
        report.println("PASS Construction: seven meshes, two projects, read-only and Geometry documents, manual/MCP history, multi-selection, batch reorder, paste, constrained moves, picking, navigation and viewer toggles");
    }

    private static double worldX(McpSyncClient c,Object id) throws Exception {
        return ((Number)((List<?>)call(c,"get_object_properties",Map.of("id",id)).get("worldTranslation")).getFirst()).doubleValue();
    }

    private static javax.swing.AbstractButton findButton(java.awt.Container parent,String tooltip) {
        for (var item:parent.getComponents()) {
            if (item instanceof javax.swing.AbstractButton b && tooltip.equals(b.getToolTipText())) return b;
            if (item instanceof java.awt.Container nested) {
                var match=findButton(nested,tooltip);
                if (match!=null) return match;
            }
        }
        return null;
    }

    private static void testProjects(McpSyncClient c,SceneApplication app,ProjectAssetManager manager,Path folder) throws Exception {
        var otherFolder=org.openide.filesystems.FileUtil.createFolder(folder.resolveSibling("other-project").toFile());
        otherFolder.createData(".qa-scene-project");
        var other=org.netbeans.api.project.ProjectManager.getDefault().findProject(otherFolder).getLookup().lookup(ProjectAssetManager.class);
        try (var stream=otherFolder.createData("Scene.j3o").getOutputStream()) {
            com.jme3.export.binary.BinaryExporter.getInstance().save(new Node("Other"),stream);
        }
        var projects=org.netbeans.api.project.ui.OpenProjects.getDefault();
        var pair=new org.netbeans.api.project.Project[]{manager.getProject(),other.getProject()};
        projects.open(pair,false);
        projects.openProjects().get(15,TimeUnit.SECONDS);
        try {
            var root=call(c,"get_scene_tree",Map.of()).get("id");
            call(c,"open_scene",Map.of("project",otherFolder.getPath(),"asset","Scene.j3o"));
            check("Other".equals(call(c,"get_scene_tree",Map.of()).get("name")),"Other project resolved same key");
            check(rejected(c,"get_object_properties",Map.of("id",root)),"Previous project ID invalidated");
            call(c,"create_primitive",Map.of("name","Standalone","shape","sphere"));
            var geometryFile=otherFolder.createData("Standalone.j3o");
            var req=edt(app::getCurrentSceneRequest);
            app.enqueue(() -> {
                var geometry=((Node)req.getRootNode()).getChild("Standalone");
                try(var stream=geometryFile.getOutputStream()) {
                    com.jme3.export.binary.BinaryExporter.getInstance().save(geometry,stream);
                }
                return true;
            }).get(5,TimeUnit.SECONDS);
            call(c,"open_scene",Map.of("asset","Standalone.j3o","onModified","save"));
            var children=(List<?>)call(c,"get_scene_tree",Map.of()).get("children");
            var gid=((Map<?,?>)children.getFirst()).get("id");
            call(c,"transform_object",Map.of("id",gid,"translation",List.of(1,2,3)));
            check(rejected(c,"create_node",Map.of("name","Lost sibling")),"Protect synthetic root");
            call(c,"open_scene",Map.of("project",manager.getAssetFolder().getPath(),"asset","Scene.j3o","onModified","save"));
            var imported=other.loadModel("Standalone.j3o");
            check(imported instanceof Geometry && imported.getLocalTranslation().equals(new com.jme3.math.Vector3f(1,2,3)),
                    "Standalone Geometry persists without wrapper");
            Path file=org.openide.filesystems.FileUtil.toFile(geometryFile).toPath();
            Files.setAttribute(file,"dos:readonly",true);
            try {
                call(c,"open_scene",Map.of("project",otherFolder.getPath(),"asset","Standalone.j3o"));
                Object target=((Map<?,?>)((List<?>)call(c,"get_scene_tree",Map.of()).get("children")).getFirst()).get("id");
                check(rejected(c,"transform_object",Map.of("id",target,"scale",List.of(2,2,2))),"Read-only file rejects mutation");
                call(c,"open_scene",Map.of("project",manager.getAssetFolder().getPath(),"asset","Scene.j3o"));
            } finally { Files.setAttribute(file,"dos:readonly",false); }
        } finally { projects.close(new org.netbeans.api.project.Project[]{other.getProject()}); }
    }
}
