package qa;

import com.jme3.export.binary.BinaryExporter;
import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.scene.*;
import com.jme3.scene.shape.Box;
import io.modelcontextprotocol.client.*;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static qa.Probe.*;

final class ReliabilityProbe {
    static McpSyncClient connect() {
        var transport=HttpClientStreamableHttpTransport.builder("http://127.0.0.1:"+Integer.getInteger("jme.mcp.port",8765))
                .httpRequestCustomizer((builder,method,uri,body,ctx)->builder.header("Authorization","Bearer "+System.getenv("JME_MCP_TOKEN"))).build();
        var client=McpClient.sync(transport).requestTimeout(java.time.Duration.ofSeconds(100)).build();
        client.initialize();
        return client;
    }
    static void run(McpSyncClient first,SceneApplication app,ProjectAssetManager manager,Path folder,PrintWriter log) throws Exception {
        var projects=org.netbeans.api.project.ui.OpenProjects.getDefault();
        projects.open(new org.netbeans.api.project.Project[]{manager.getProject()},false);
        projects.openProjects().get(15,TimeUnit.SECONDS);
        String project=manager.getAssetFolder().getPath();
        var assets=Probe.invoke(first,new CallToolRequest("list_assets",Map.of("project",project)));
        check(!assets.isError() && assets.content().toString().contains("Scene.j3o"),"Active project's scene asset");
        call(first,"create_scene",Map.of("project",project,"asset","Reliability.j3o","onModified","save"));
        var args=Map.<String,Object>of("name","Single edit","requestId",UUID.randomUUID().toString(),"expiresAt",System.currentTimeMillis()+180000);
        try(var second=connect(); var workers=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=workers.submit(()->call(first,"create_node",args));
            var b=workers.submit(()->call(second,"create_node",args));
            check(a.get(20,TimeUnit.SECONDS).equals(b.get(20,TimeUnit.SECONDS)),"Concurrent retry result");
            check(((List<?>)call(first,"get_scene_tree",Map.of()).get("children")).size()==1,"Exactly one write");
            check(call(second,"get_scene_request",Map.of("requestId",args.get("requestId"))).get("state").equals("completed"),"Request receipt");
            var conflict=new HashMap<>(args); conflict.put("name","conflict");
            check(ConstructionProbe.rejected(second,"create_node",conflict),"Conflicting retry");
            conflict.put("expiresAt",System.currentTimeMillis()-100); conflict.put("requestId",UUID.randomUUID().toString());
            check(ConstructionProbe.rejected(second,"create_node",conflict),"Expired write");
            var abandoned=Map.<String,Object>of("name","Disconnected edit","requestId",UUID.randomUUID().toString(),"expiresAt",System.currentTimeMillis()+90000);
            var held=new CountDownLatch(1);
            var release=new CountDownLatch(1);
            app.enqueue(()->{held.countDown();return release.await(3,TimeUnit.SECONDS);});
            try(var http=java.net.http.HttpClient.newHttpClient()) {
                check(held.await(2,TimeUnit.SECONDS),"Hold render for deterministic disconnect");
                var body=io.modelcontextprotocol.json.McpJsonDefaults.getMapper().writeValueAsString(Map.of("jsonrpc","2.0","id",7,
                        "method","tools/call","params",Map.of("name","create_node","arguments",abandoned)));
                var message=java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+Integer.getInteger("jme.mcp.port",8765)+"/mcp"))
                        .header("Content-Type","application/json").header("Accept","application/json, text/event-stream")
                        .header("Authorization","Bearer "+System.getenv("JME_MCP_TOKEN")).POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build();
                var lost=http.sendAsync(message,java.net.http.HttpResponse.BodyHandlers.discarding());
                long by=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
                while(Probe.invoke(second,new CallToolRequest("get_scene_request",Map.of("requestId",abandoned.get("requestId")))).isError()){
                    check(System.nanoTime()<by,"Disconnected write admission");Thread.sleep(10);
                }
                check(lost.cancel(true),"Client disconnected before receiving a reply");
            }finally{release.countDown();}
            call(second,"create_node",abandoned);
            check(((List<?>)call(second,"get_scene_tree",Map.of()).get("children")).size()==2,"Disconnect retry produced exactly one extra node");
            check(ConstructionProbe.rejected(second,"create_scene",Map.of("asset","../Outside.j3o","project",project)),"Project scope");
            check(!Files.exists(folder.resolveSibling("Outside.j3o")),"Rejected destination");
            Object root=call(first,"get_scene_tree",Map.of()).get("id");
            String key=UUID.randomUUID().toString();
            var bake=Map.<String,Object>of("id",root,"name","Cancelled probe","requestId",key,"expiresAt",System.currentTimeMillis()+120000);
            var outcome=workers.submit(()->Probe.invoke(first,new CallToolRequest("bake_light_probe",bake)));
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
            while(Probe.invoke(second,new CallToolRequest("get_scene_request",Map.of("requestId",key))).isError()) {
                if(System.nanoTime()>end) throw new AssertionError("Missing running receipt");
                Thread.sleep(10);
            }
            check(call(second,"cancel_scene_request",Map.of("requestId",key)).get("state").equals("cancelled"),"Cancelled preparing probe");
            call(second,"save_scene",Map.of());
            call(second,"close_scene",Map.of());
            call(second,"open_scene",Map.of("project",project,"asset","Reliability.j3o"));
            check(Boolean.TRUE.equals(outcome.get(100,TimeUnit.SECONDS).isError()),"Abandoned probe failed safely");
            check(ConstructionProbe.rejected(second,"rename_object",Map.of("id",root,"name","stale")),"Reopened document rejects stale IDs");
            check(((List<?>)call(first,"get_scene_tree",Map.of()).get("children")).size()==2,"Intact reopened document");
        }
        log.println("PASS two clients, concurrent replay, expired write, cancellation, document switch and stale IDs");
        for(int count:List.of(8,1024)) {
            var branch=new Node("Benchmark "+count);
            var shared=new Box(1,1,1);
            var mat=new com.jme3.material.Material(manager,"Common/MatDefs/Misc/Unshaded.j3md");
            for(int i=0;i<count;i++) {
                var g=new Geometry("Item "+i,shared);g.setMaterial(mat);branch.attachChild(g);
            }
            String asset="Benchmark"+count+".j3o";
            BinaryExporter.getInstance().save(branch,folder.resolve(asset).toFile());
            org.openide.filesystems.FileUtil.refreshFor(folder.resolve(asset).toFile());
            long start=System.nanoTime();
            call(first,"open_scene",Map.of("project",project,"asset",asset));
            long open=ms(start); start=System.nanoTime();
            int offset=0;
            Set<Object> unique=new HashSet<>();
            Object parent=null;
            while(offset<count) {
                var page=call(first,"get_scene_tree",Map.of("limit",128,"offset",offset));
                parent=page.get("parent");
                for(var row:(List<?>)page.get("items")) check(unique.add(((Map<?,?>)row).get("id")),"Duplicate paged ID");
                int next=((Number)page.get("nextOffset")).intValue();
                check(next>offset && next<=count,"Page progression");offset=next;
            }
            check(unique.size()==count,"Complete paginated hierarchy");
            long pages=ms(start);start=System.nanoTime();
            call(first,"create_node",Map.of("name","Bench edit","parent",parent));
            long edit=ms(start);start=System.nanoTime();
            check(!Probe.invoke(first,new CallToolRequest("take_screenshot",Map.of())).isError(),"Benchmark capture");
            long capture=ms(start);start=System.nanoTime();
            call(first,"save_scene",Map.of());long save=ms(start);
            start=System.nanoTime();app.enqueue(()->true).get(5,TimeUnit.SECONDS);long render=ms(start);
            var runtime=Runtime.getRuntime();
            long heapMiB=(runtime.totalMemory()-runtime.freeMemory())/1048576;
            log.printf("BENCH objects=%d openMs=%d pagesMs=%d editMs=%d captureMs=%d saveMs=%d renderMs=%d heapMiB=%d%n",
                    count,open,pages,edit,capture,save,render,heapMiB);
            check(heapMiB<2048,"Measured SDK heap exceeds the 2 GiB acceptance budget");
            check(open<15000 && pages<10000 && edit<5000 && capture<10000 && save<10000 && render<3000,"Editor latency budget");
            call(first,"close_scene",Map.of());
            call(first,"open_scene",Map.of("project",project,"asset",asset));
            check(((Number)call(first,"get_scene_tree",Map.of("limit",1)).get("total")).intValue()==count+1,"Saved benchmark scene");
        }
        log.println("PASS small and large shared-mesh scenes, pagination, render and save/reopen");
    }
    private static long ms(long start){return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);}
}
