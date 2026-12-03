package qa;

import com.jme3.asset.ModelKey;
import com.jme3.export.binary.BinaryExporter;
import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.scene.Geometry;
import com.jme3.scene.shape.Box;
import io.modelcontextprotocol.client.McpSyncClient;
import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.swing.text.AbstractDocument;
import javax.swing.text.Document;
import org.openide.windows.TopComponent;
import static qa.Probe.*;

final class MaterialWorkflowProbe {
    static final List<String> TOOLS=List.of("get_material_source","replace_material_source","material_batch",
            "get_material_history","undo_material","redo_material","set_material_editor_options","store_material_texture");

    private static String revision(McpSyncClient c) throws Exception {
        return (String)call(c,"get_material_history",Map.of()).get("revision");
    }
    private static String source(McpSyncClient c) throws Exception {
        return (String)call(c,"get_material_source",Map.of()).get("text");
    }
    private static Map<String,Object> batch(String revision,String find,String value) {
        return Map.of("revision",revision,"edits",List.of(Map.of("find",find,"replace",value)));
    }
    static void run(McpSyncClient c,Path root,ProjectAssetManager manager,PrintWriter log) throws Exception {
        String project=manager.getAssetFolder().getPath(),key="WorkshopShared.j3m";
        call(c,"create_material",Map.of("project",project,"asset",key,"definition","Common/MatDefs/Misc/Unshaded.j3md","name","Shared"));
        var options=call(c,"set_material_editor_options",Map.of("view","source","saveImmediate",false,"revision",revision(c)));
        check("source".equals(options.get("view")) && Boolean.FALSE.equals(options.get("saveImmediate")),"Native source tab and draft mode");
        String initial=source(c);
        String styled=initial.replace("MaterialParameters {","MaterialParameters {\n        Color : 1 0 0 1 // finish");
        check(ConstructionProbe.rejected(c,"replace_material_source",Map.of("revision",revision(c),"text",styled.substring(0,styled.lastIndexOf('}')))),
                "Reject incomplete root before publishing");
        call(c,"replace_material_source",Map.of("revision",revision(c),"text",styled));
        var entry=call(c,"get_material_history",Map.of());
        check(Boolean.TRUE.equals(entry.get("canUndo")) && Files.readString(root.resolve(key)).equals(initial),"Undoable unsaved source");
        var editor=edt(()->TopComponent.getRegistry().getActivated());
        edt(()->{
            var doc=(AbstractDocument)editor.getLookup().lookup(Document.class);
            doc.replace(0,doc.getLength(),"unfinished draft",null);
            return null;
        });
        String invalidRevision=revision(c);
        check(source(c).equals("unfinished draft"),"Read invalid native draft");
        check(ConstructionProbe.rejected(c,"replace_material_source",Map.of("revision",invalidRevision,"text","still invalid")),"Invalid replacement rejected");
        call(c,"replace_material_source",Map.of("revision",invalidRevision,"text",styled));
        call(c,"undo_material",Map.of("revision",revision(c)));
        check(source(c).equals("unfinished draft"),"Undo repair restores exact invalid text");
        call(c,"undo_material",Map.of("revision",revision(c)));
        check(source(c).equals(styled),"Native typing in shared history");
        call(c,"redo_material",Map.of("revision",revision(c)));
        call(c,"redo_material",Map.of("revision",revision(c)));
        String rev=revision(c);
        check(ConstructionProbe.rejected(c,"material_batch",Map.of("revision",rev,"edits",List.of(
                Map.of("find","Shared","replace","Temporary"),Map.of("find","absent","replace","x")))),"Partial batch rejected");
        check(revision(c).equals(rev) && source(c).equals(styled),"Failed batch preserves history and buffer");
        try(var other=ReliabilityProbe.connect();var workers=Executors.newVirtualThreadPerTaskExecutor()){
            var gate=new CountDownLatch(1);
            var first=workers.submit(()->{gate.await();return ConstructionProbe.rejected(c,"material_batch",batch(rev,"Shared","ClientA"));});
            var second=workers.submit(()->{gate.await();return ConstructionProbe.rejected(other,"material_batch",batch(rev,"Shared","ClientB"));});
            gate.countDown();
            check(first.get(20,TimeUnit.SECONDS)!=second.get(20,TimeUnit.SECONDS),"Exactly one concurrent writer wins");
            call(other,"undo_material",Map.of("revision",revision(other)));
            check(source(c).equals(styled) && !revision(c).equals(rev),"Revision protects undo back to identical text");
            check(ConstructionProbe.rejected(other,"material_batch",batch(rev,"Shared","Stale")),"Reject stale identical source");
            check(ConstructionProbe.rejected(other,"save_material",Map.of("revision",rev)) &&
                    ConstructionProbe.rejected(other,"close_material",Map.of("revision",rev,"onModified","discard")) &&
                    ConstructionProbe.rejected(other,"save_material_as",Map.of("revision",rev,"asset","StaleCopy.j3m")) &&
                    Files.notExists(root.resolve("StaleCopy.j3m")),"Protect stale save, copy and close");
        }
        call(c,"set_material_editor_options",Map.of("revision",revision(c),"view","design"));
        call(c,"save_material",Map.of());
        for(String scene:List.of("SharedA.j3o","SharedB.j3o")){
            var geometry=new Geometry(scene,new Box(1,1,1));
            geometry.setMaterial(manager.loadMaterial(key));
            BinaryExporter.getInstance().save(geometry,root.resolve(scene).toFile());
        }
        var image=new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var bytes=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image,"png",bytes);
        String png=Base64.getEncoder().encodeToString(bytes.toByteArray());
        var args=Map.<String,Object>of("revision",revision(c),"asset","Shared.png","png",png);
        call(c,"store_material_texture",args);
        check(ConstructionProbe.rejected(c,"store_material_texture",args),"Prevent PNG overwrite");
        check(ConstructionProbe.rejected(c,"store_material_texture",Map.of("revision",revision(c),"asset","../Escape.png","png",png)),"Project path confinement");
        check(ConstructionProbe.rejected(c,"store_material_texture",Map.of("revision",revision(c),"asset","Invalid.png","png","AAAA")) && !Files.exists(root.resolve("Invalid.png")),"Invalid image leaves no asset");
        call(c,"set_material_texture",Map.of("parameter","ColorMap","asset","Shared.png"));
        var edits=List.of(Map.of("find","1 0 0 1","replace","0 1 0 1"),Map.of("find","// finish","replace","// shared finish"));
        call(c,"material_batch",Map.of("revision",revision(c),"edits",edits));
        call(c,"save_material",Map.of());
        for(String scene:List.of("SharedA.j3o","SharedB.j3o")){
            var geometry=(Geometry)manager.loadModel(new ModelKey(scene));
            var material=geometry.getMaterial();
            check(key.equals(material.getAssetName()) && material.getParam("Color").getValueAsString().equals("0.0 1.0 0.0 1.0")
                    && material.getTextureParam("ColorMap").getTextureValue().getKey().getName().equals("Shared.png"),"Reopened shared material in "+scene);
        }
        String closedRevision=revision(c);
        call(c,"close_material",Map.of());
        call(c,"open_material",Map.of("project",project,"asset",key));
        check(ConstructionProbe.rejected(c,"material_batch",batch(closedRevision,"Shared","Stale")),"Reject closed session token");
        check(source(c).contains("// shared finish"),"Preserved source after reopen");
        call(c,"close_material",Map.of());
        log.println("PASS native source repair, mixed history, two concurrent clients, atomic batches, PNG assets and two scenes sharing the saved material");
    }
}
