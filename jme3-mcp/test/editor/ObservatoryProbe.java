package qa;

import com.jme3.gde.core.assets.ProjectAssetManager;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.*;
import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;
import static qa.Probe.*;

final class ObservatoryProbe {
    static void verifyPublished(McpSyncClient c,Path path)throws Exception {
        var folder=org.openide.filesystems.FileUtil.toFileObject(path.toFile());
        var project=org.netbeans.api.project.ProjectManager.getDefault().findProject(folder);
        check(project!=null,"Native SDK project recognized");
        var ide=org.netbeans.api.project.ui.OpenProjects.getDefault();
        ide.open(new org.netbeans.api.project.Project[]{project},false);
        ide.openProjects().get(30,java.util.concurrent.TimeUnit.SECONDS);
        var manager=project.getLookup().lookup(ProjectAssetManager.class);
        check(manager!=null,"Project asset manager registered");
        Path frames=Files.createDirectories(path.getParent().resolve("tour-frames"));
        int frame=0,stage=0;
        double[][] camera={{26,17,36},{4,11,22},{21,8,19},{11,7,19},{22,14,32}};
        double[][] target={{0,3,-2},{-6,5,-2},{4,3,-1},{-1,2.4,6.4},{0,3,-2}};
        for(String name:List.of("01-Llegada","02-Operacion","03-Borrasca","04-Reparacion","05-Recuperacion")){
            call(c,"open_scene",Map.of("project",manager.getAssetFolder().getPath(),"asset","Scenes/"+name+".j3o"));
            id(c,"Rover de mantenimiento");id(c,"Vapor de averia");id(c,"NavMesh");
            var deps=call(c,"get_scene_dependencies",Map.of());
            check(List.of().equals(deps.get("missingAtLoad")),"Unresolved resources "+name+": "+deps.get("missingAtLoad"));
            if(name.startsWith("04") || name.startsWith("05")){
                var cargo=call(c,"get_object_properties",Map.of("id",id(c,"Caja de repuestos")));
                var data=(Map<?,?>)cargo.get("userData");
                check(data.containsKey("ClaudeAcceptance") && data.containsKey("CodexAcceptance"),"Repair signatures after reopening "+name);
            }
            call(c,"set_viewer_display",Map.of("cameraLight",false,"stats",false,"pbrSky",false));
            call(c,"set_viewport_options",Map.of("grid",false,"selectionOutline",false));
            Object antenna=id(c,"Radiotelescopio A-09");
            boolean moving=stage==1 || stage==4;
            if(moving)call(c,"preview_animation",Map.of("id",antenna,"system","modern","action","play","clip","Barrido de azimut"));
            double[] p=camera[stage],t=target[stage];
            for(int i=0;i<36;i++){
                double angle=(i-17.5)*.0035,dx=p[0]-t[0],dz=p[2]-t[2];
                call(c,"set_viewport_camera",Map.of("position",List.of(t[0]+Math.cos(angle)*dx-Math.sin(angle)*dz,p[1],t[2]+Math.sin(angle)*dx+Math.cos(angle)*dz),
                        "lookAt",List.of(t[0],t[1],t[2]),"near",.15,"far",450,"fov",44));
                Thread.sleep(60);
                var shot=invoke(c,new CallToolRequest("take_screenshot",Map.of()));
                Files.write(frames.resolve(String.format(Locale.ROOT,"%04d.png",frame++)),
                        Base64.getDecoder().decode(((ImageContent)shot.content().getFirst()).data()));
            }
            if(moving)call(c,"preview_animation",Map.of("id",antenna,"system","modern","action","stop"));
            stage++;
        }
    }
    static Object id(McpSyncClient c,String name)throws Exception {
        Object id=ProcessingProbe.find(ProcessingProbe.tree(c),name);
        check(id!=null,"Missing observatory object "+name);
        return id;
    }
    static void run(McpSyncClient c,ProjectAssetManager manager,Path assets,Path profile,PrintWriter log)throws Exception {
        var ide=org.netbeans.api.project.ui.OpenProjects.getDefault();
        ide.open(new org.netbeans.api.project.Project[]{manager.getProject()},false);
        ide.openProjects().get(30,java.util.concurrent.TimeUnit.SECONDS);
        new ObservatoryModel(manager,assets).build();
        org.openide.filesystems.FileUtil.refreshFor(assets.toFile());
        String project=manager.getAssetFolder().getPath();
        call(c,"create_scene",Map.of("project",project,"asset","Scenes/01-Llegada.j3o"));
        call(c,"add_model",Map.of("asset","Models/Cumbre.j3o"));
        Object rover=call(c,"add_model",Map.of("asset","Models/Rover.j3o")).get("id");
        call(c,"reparent_object",Map.of("id",rover,"parent",id(c,"Cumbre Nueve")));
        Object receiver=id(c,"Receptor");
        ProcessingProbe.process(c,receiver,"tangents","apply",Map.of());
        ProcessingProbe.process(c,receiver,"lod","apply",Map.of("values",List.of(.4,.7)));
        ProcessingProbe.process(c,id(c,"Campo fotovoltaico"),"atlas","apply",Map.of("size",256,"destination","Textures/Paneles"));
        ProcessingProbe.process(c,id(c,"Acceso y plataforma"),"navigation","apply",Map.of("cellSize",.4,"minTraversableHeight",1.5,"maxTraversableStep",.65));
        call(c,"set_render_properties",Map.of("id",id(c,"NavMesh"),"cullHint","Always"));
        call(c,"transform_object",Map.of("id",rover,"translation",List.of(-1,0,14)));
        Object audio=call(c,"add_audio_node",Map.of("name","Motor diesel","parent",id(c,"Grupo electrogeno"),"asset","Sounds/Generador.wav")).get("id");
        call(c,"update_audio_node",Map.of("id",audio,"looping",true,"volume",.42,"positional",true));
        Path photos=Files.createDirectories(profile.resolve("observatory"));
        shot(c,photos,"01-Llegada",List.of(26,17,36),List.of(0,3,-2));
        next(c,"02-Operacion");
        Object mount=id(c,"Radiotelescopio A-09");
        call(c,"preview_animation",Map.of("id",mount,"system","modern","action","play","clip","Barrido de azimut"));
        Thread.sleep(700);
        call(c,"preview_animation",Map.of("id",mount,"system","modern","action","stop"));
        call(c,"transform_object",Map.of("id",id(c,"Azimut"),"rotation",List.of(0,.52,0)));
        shot(c,photos,"02-Operacion",List.of(4,11,22),List.of(-6,5,-2));
        next(c,"03-Borrasca");
        call(c,"set_render_properties",Map.of("id",id(c,"Horizonte de alta montana"),"cullHint","Always"));
        call(c,"add_model",Map.of("asset","Models/Borrasca.j3o"));
        daylight(c,true);
        call(c,"update_particle_emitter",Map.of("id",id(c,"Vapor de averia"),"rate",18));
        shot(c,photos,"03-Borrasca",List.of(21,8,19),List.of(4,3,-1));
        next(c,"04-Reparacion");
        try(var second=ReliabilityProbe.connect()){
            var car=id(second,"Rover de mantenimiento");
            call(second,"transform_object",Map.of("id",car,"translation",List.of(3,0,8),"rotation",List.of(0,-.55,0)));
            call(c,"undo_scene",Map.of()); call(second,"redo_scene",Map.of());
            Object cargo=id(c,"Caja de repuestos");
            call(second,"reparent_object",Map.of("id",cargo,"parent",id(c,"Cumbre Nueve")));
            call(second,"transform_object",Map.of("id",cargo,"translation",List.of(.2,2.04,7)));
            call(c,"add_scene_control",Map.of("id",id(c,"Plataforma de carga"),"type","rigidBody","mass",0));
            call(c,"add_scene_control",Map.of("id",cargo,"type","rigidBody","mass",2.5));
            double y=2.04;
            try {
                call(c,"set_physics_preview",Map.of("enabled",true));
                for(int i=0;i<30 && y>.60;i++){
                    Thread.sleep(120);
                    var coords=(List<?>)call(c,"get_object_properties",Map.of("id",cargo)).get("worldTranslation");
                    y=((Number)coords.get(1)).doubleValue();
                }
                check(y>.25 && y<=.60,"Cargo on platform, measured y="+y);
            }finally{call(c,"set_physics_preview",Map.of("enabled",false));}
            call(c,"transform_object",Map.of("id",cargo,"translation",List.of(.2,.51,7)));
            var vehicle=call(c,"add_scene_control",Map.of("id",car,"type","vehicle","mass",60)).get("id");
            for(int x:List.of(-1,1))for(int z:List.of(-1,1))
                call(c,"edit_vehicle_wheel",Map.of("id",car,"controlId",vehicle,"action","add",
                        "location",List.of(x,.53,z*1.17),"front",z>0));
            log.println("Rover with four wheels and cargo released onto the platform, measured y="+y);
            if(Boolean.getBoolean("jme.qa.clients")){
                Files.writeString(profile.resolve("clients.ready"),cargo.toString());
                long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.MINUTES.toNanos(8);
                while(!Files.exists(profile.resolve("clients.done")) && System.nanoTime()<deadline)Thread.sleep(150);
                var metadata=(Map<?,?>)call(c,"get_object_properties",Map.of("id",cargo)).get("userData");
                check(metadata.containsKey("CodexAcceptance") && metadata.containsKey("ClaudeAcceptance"),"CLI repair log");
                log.println("PASS repair inspection written by Codex CLI and Claude Code");
            }
        }
        shot(c,photos,"04-Reparacion",List.of(11,7,19),List.of(-1,2.4,6.4));
        next(c,"05-Recuperacion");
        call(c,"delete_object",Map.of("id",id(c,"Frente de tormenta")));
        call(c,"set_render_properties",Map.of("id",id(c,"Horizonte de alta montana"),"cullHint","Inherit"));
        daylight(c,false);
        call(c,"update_particle_emitter",Map.of("id",id(c,"Vapor de averia"),"rate",0));
        call(c,"transform_object",Map.of("id",id(c,"Azimut"),"rotation",List.of(0,-.32,0)));
        call(c,"save_scene",Map.of());
        call(c,"close_scene",Map.of());
        call(c,"open_scene",Map.of("project",project,"asset","Scenes/05-Recuperacion.j3o"));
        id(c,"Motor diesel"); id(c,"Caja de repuestos");
        shot(c,photos,"05-Recuperacion",List.of(22,14,32),List.of(0,3,-2));
        call(c,"open_scene",Map.of("project",project,"asset","Scene.j3o"));
        log.println("PASS Cumbre Nueve: five saved scenes and viewport captures, two authenticated MCP clients, undo/redo and reopen");
        log.flush();
    }
    static void daylight(McpSyncClient c,boolean storm)throws Exception {
        Object site=id(c,"Cumbre Nueve");
        for(Object item:(List<?>)call(c,"get_object_properties",Map.of("id",site)).get("lights")){
            Map<?,?> light=(Map<?,?>)item;
            boolean sun="Sol de invierno".equals(light.get("name"));
            call(c,"update_light",Map.of("id",site,"lightId",light.get("lightId"),"color",storm?
                    (sun?List.of(.42,.43,.48):List.of(.29,.35,.46)):
                    (sun?List.of(.99,.9,.77):List.of(.51,.60,.70))));
        }
    }
    static void next(McpSyncClient c,String name)throws Exception {
        call(c,"save_scene_as",Map.of("asset","Scenes/"+name+".j3o"));
    }
    static void shot(McpSyncClient c,Path dir,String name,List<Number> pos,List<Number> target)throws Exception {
        call(c,"save_scene",Map.of());
        call(c,"set_viewer_display",Map.of("cameraLight",false,"stats",false,"pbrSky",false));
        call(c,"set_viewport_options",Map.of("grid",false,"selectionOutline",false));
        call(c,"set_scene_cursor",Map.of("position",List.of(500,500,500)));
        call(c,"set_viewport_camera",Map.of("position",pos,"lookAt",target,"near",.15,"far",450,"fov",44));
        Thread.sleep(900);
        var result=invoke(c,new CallToolRequest("take_screenshot",Map.of()));
        check(!Boolean.TRUE.equals(result.isError()),"Observatory viewport capture");
        byte[] bytes=Base64.getDecoder().decode(((ImageContent)result.content().getFirst()).data());
        Files.write(dir.resolve(name+".png"),bytes);
    }
}
