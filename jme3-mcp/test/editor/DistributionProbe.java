package qa;

import java.io.File;
import java.io.PrintWriter;
import java.net.*;
import java.util.concurrent.TimeUnit;
import org.netbeans.api.autoupdate.*;
import org.openide.modules.Modules;
import static qa.Probe.check;

final class DistributionProbe {
    private static final String MODULE="com.jme3.gde.mcp";
    static void run(PrintWriter log) throws Exception {
        var phase=org.openide.modules.Places.getUserDirectory().toPath().resolve("distribution.phase");
        if(java.nio.file.Files.notExists(phase)){
            check(Modules.getDefault().findCodeNameBase(MODULE)==null,"MCP absent in clean cluster");
            install(System.getProperty("jme.qa.previous"),false,log);
            migrationScene(true,log);
            java.nio.file.Files.writeString(phase,"installed");
            log.println("RESTART DISTRIBUTION");
            return;
        }
        if(java.nio.file.Files.readString(phase).equals("installed")){
            java.nio.file.Files.writeString(phase,"updated");
            if(install(System.getProperty("jme.qa.current"),true,log)) return;
        }
        if(java.nio.file.Files.readString(phase).equals("updated")){
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
            while(true){
                try(var client=ReliabilityProbe.connect()){
                    check(client.listTools().tools().stream().anyMatch(t->t.name().equals("get_scene_request")),"Updated MCP is serving");break;
                }catch(RuntimeException starting){if(System.nanoTime()>until)throw starting;Thread.sleep(200);}
            }
            migrationScene(false,log);
            log.println("PASS updated module active after restart");

            var unit=UpdateManager.getDefault().getUpdateUnits(UpdateManager.TYPE.MODULE).stream()
                    .filter(u->MODULE.equals(u.getCodeName())).findFirst().orElseThrow();
            var disable=OperationContainer.createForDirectDisable();
            check(disable.add(unit.getInstalled())!=null,"Disable available");
            check(disable.getSupport().doOperation(null)==null,"Disable running server before removing its libraries");
            var remove=OperationContainer.createForDirectUninstall();
            check(remove.add(unit.getInstalled())!=null,"Uninstall available");
            var support=remove.getSupport();
            var restart=support.doOperation(null);
            java.nio.file.Files.writeString(phase,"removed");
            if(restart!=null){support.doRestartLater(restart);log.println("RESTART DISTRIBUTION");return;}
        }
        var remaining=Modules.getDefault().findCodeNameBase(MODULE);
        check(remaining==null || !remaining.isEnabled(),"MCP disabled after removal");
        long by=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(true){
            try(var socket=new Socket()){socket.connect(new InetSocketAddress("127.0.0.1",Integer.getInteger("jme.mcp.port")),250);}
            catch(java.net.ConnectException expected){break;}
            check(System.nanoTime()<by,"Listener still active after uninstall");Thread.sleep(100);
        }
        check(java.nio.file.Files.notExists(phase.getParent().resolve("modules/com-jme3-gde-mcp.jar")),"MCP binary removed");
        log.println("PASS DISTRIBUTION");
    }
    private static void migrationScene(boolean create,PrintWriter log) throws Exception {
        var path=org.openide.modules.Places.getUserDirectory().toPath().resolve("migration-assets");
        if(create){
            java.nio.file.Files.createDirectory(path);
            java.nio.file.Files.createFile(path.resolve(".qa-scene-project"));
            com.jme3.export.binary.BinaryExporter.getInstance().save(new com.jme3.scene.Node("Migration"),path.resolve("Upgrade.j3o").toFile());
        }
        var dir=org.openide.filesystems.FileUtil.toFileObject(org.openide.filesystems.FileUtil.normalizeFile(path.toFile()));
        var manager=org.netbeans.api.project.ProjectManager.getDefault().findProject(dir).getLookup().lookup(com.jme3.gde.core.assets.ProjectAssetManager.class);
        var doc=(com.jme3.gde.core.assets.BinaryModelDataObject)org.openide.loaders.DataObject.find(dir.getFileObject("Upgrade.j3o"));
        var app=Probe.edt(com.jme3.gde.core.scene.SceneApplication::getApplication);
        Probe.openScene(app,doc);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(true){
            var connection=(HttpURLConnection)URI.create("http://127.0.0.1:"+Integer.getInteger("jme.mcp.port",8765)+"/mcp").toURL().openConnection();
            try{
                connection.setReadTimeout(500);connection.setConnectTimeout(500);
                if(connection.getResponseCode()==401)break;
            }catch(java.io.IOException starting){ /* ModuleInstall starts the endpoint asynchronously. */ }
            finally{connection.disconnect();}
            check(System.nanoTime()<deadline,"MCP startup after installation");
            Thread.sleep(100);
        }
        try(var client=ReliabilityProbe.connect()){
            if(Boolean.getBoolean("jme.qa.terrainUpgrade")){
                var ide=org.netbeans.api.project.ui.OpenProjects.getDefault();
                ide.open(new org.netbeans.api.project.Project[]{manager.getProject()},false);
                ide.openProjects().get(15,TimeUnit.SECONDS);
                var document=java.util.Map.<String,Object>of("project",manager.getAssetFolder().getPath(),"asset","UpgradeTerrain.j3o");
                if(create){
                    var args=new java.util.HashMap<>(document);
                    args.putAll(java.util.Map.of("mode","flat","size",33,"patchSize",17,"alphaSize",32));
                    Probe.call(client,"create_terrain",args);
                    Probe.call(client,"sculpt_terrain",java.util.Map.of("brush","level","height",8,"precise",true,"radius",4,"strength",1,"points",java.util.List.of(java.util.List.of(8,8))));
                    Probe.call(client,"close_terrain",java.util.Map.of("onModified","save"));
                }else{
                    check("20".equals(Modules.getDefault().findCodeNameBase(MODULE).getImplementationVersion()),"Active r20 implementation");
                    Probe.call(client,"open_terrain",document);
                    var samples=(java.util.List<?>)Probe.call(client,"sample_terrain_heights",java.util.Map.of("points",java.util.List.of(java.util.List.of(8,8)))).get("samples");
                    check(((Number)((java.util.Map<?,?>)samples.getFirst()).get("height")).floatValue()==8,"r17 terrain persisted after update");
                    Probe.call(client,"set_terrain_lod",java.util.Map.of("multiplier",3));
                    Probe.call(client,"close_terrain",java.util.Map.of("onModified","save"));
                    log.println("PASS reopened and edited r17 terrain in r20");
                }
                Probe.call(client,"open_scene",java.util.Map.of("project",manager.getAssetFolder().getPath(),"asset","Upgrade.j3o"));
            }
            if(System.getProperty("jme.qa.materialUpdate")!=null){
                var ide=org.netbeans.api.project.ui.OpenProjects.getDefault();
                ide.open(new org.netbeans.api.project.Project[]{manager.getProject()},false);
                ide.openProjects().get(15,TimeUnit.SECONDS);
                var document=java.util.Map.<String,Object>of("project",manager.getAssetFolder().getPath(),"asset","Upgrade.j3m");
                if(create){
                    var args=new java.util.HashMap<>(document);
                    args.put("definition","Common/MatDefs/Misc/Unshaded.j3md");
                    Probe.call(client,"create_material",args);
                    Probe.call(client,"set_material_scalar",java.util.Map.of("parameter","PointSize","value",7));
                    Probe.call(client,"save_material",java.util.Map.of());
                }else{
                    Probe.call(client,"open_material",document);
                    var source=Probe.call(client,"get_material_source",java.util.Map.of());
                    check(source.get("text").toString().contains("PointSize : 7.0"),"r12 material preserved");
                    Probe.call(client,"material_batch",java.util.Map.of("revision",source.get("revision"),"edits",
                            java.util.List.of(java.util.Map.of("find","PointSize : 7.0","replace","PointSize : 9.0"))));
                    Probe.call(client,"save_material",java.util.Map.of());
                    log.println("PASS upgraded MCP and native Material Editor edit a saved r12 material");
                }
                Probe.call(client,"close_material",java.util.Map.of());
            }
            if(create){
                var tools=client.listTools().tools();
                log.println("Starting catalogue "+tools.size()+" tools");
                if("0".equals(Modules.getDefault().findCodeNameBase(MODULE).getImplementationVersion())) check(tools.size()==8,"Original MVP catalogue");
                Probe.call(client,"create_primitive",java.util.Map.of("shape","box","name","SurvivesUpgrade"));
                Probe.call(client,"save_scene",java.util.Map.of());
            }else{
                check(Probe.call(client,"get_scene_tree",java.util.Map.of()).toString().contains("SurvivesUpgrade"),"Original document after update");
                log.println("PASS reopened original saved geometry after update");
            }
        }
    }

    private static boolean install(String path,boolean update,PrintWriter log) throws Exception {
        var factory=UpdateUnitProviderFactory.getDefault();
        String materialUpdate=System.getProperty("jme.qa.materialUpdate");
        String nativeUpdate=System.getProperty("jme.qa.coreUpdate",materialUpdate);
        var archives=update && nativeUpdate!=null ? new File[]{new File(nativeUpdate),new File(path)} : new File[]{new File(path)};
        var provider=factory.create("QA-"+(update?"update":"install"),archives);
        try{
            var unit=provider.getUpdateUnits(UpdateManager.TYPE.MODULE).stream().filter(u->MODULE.equals(u.getCodeName())).findFirst().orElseThrow();
            var element=unit.getAvailableUpdates().getFirst();
            var operation=update?OperationContainer.createForUpdate():OperationContainer.createForInstall();
            if(archives.length==2){
                String dependency=materialUpdate==null ? "com.jme3.gde.core" : "com.jme3.gde.materials";
                var nativeModule=provider.getUpdateUnits(UpdateManager.TYPE.MODULE).stream()
                        .filter(u->dependency.equals(u.getCodeName())).findFirst().orElseThrow();
                check(operation.add(nativeModule,nativeModule.getAvailableUpdates().getFirst())!=null,"Update "+dependency);
            }
            var info=operation.add(unit,element);
            check(info!=null && info.getBrokenDependencies().isEmpty(),"Installable "+element);
            var support=operation.getSupport();
            var download=support.doDownload(null,Boolean.FALSE,false);
            var installer=support.doValidate(download,null);
            var restart=support.doInstall(installer,null);
            if(restart!=null){
                check(update,"Initial install unexpectedly requires restart");
                support.doRestartLater(restart);
                log.println("RESTART DISTRIBUTION");
                return true;
            }
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
            while(true){
                var installed=Modules.getDefault().findCodeNameBase(MODULE);
                if(installed!=null && installed.isEnabled() && installed.getSpecificationVersion().toString().equals(element.getSpecificationVersion())) break;
                check(System.nanoTime()<deadline,"Active module "+element);
                Thread.sleep(100);
            }
            log.println("PASS "+(update?"update ":"install ")+element.getSpecificationVersion());
            return false;
        } finally {factory.remove(provider);}
    }
}
