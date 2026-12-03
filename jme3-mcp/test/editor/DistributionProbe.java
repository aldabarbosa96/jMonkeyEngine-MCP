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
        var provider=factory.create("QA-"+(update?"update":"install"),new File(path));
        try{
            var unit=provider.getUpdateUnits(UpdateManager.TYPE.MODULE).stream().filter(u->MODULE.equals(u.getCodeName())).findFirst().orElseThrow();
            var element=unit.getAvailableUpdates().getFirst();
            var operation=update?OperationContainer.createForUpdate():OperationContainer.createForInstall();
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
            var installed=Modules.getDefault().findCodeNameBase(MODULE);
            check(installed!=null && installed.isEnabled() && installed.getSpecificationVersion().toString().equals(element.getSpecificationVersion()),"Active module "+element);
            log.println("PASS "+(update?"update ":"install ")+element.getSpecificationVersion());
            return false;
        } finally {factory.remove(provider);}
    }
}
