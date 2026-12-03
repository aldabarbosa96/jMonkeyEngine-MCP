package qa;

import com.jme3.export.binary.BinaryExporter;
import com.jme3.gde.core.assets.BinaryModelDataObject;
import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.sceneexplorer.nodes.actions.*;
import com.jme3.gde.core.undoredo.SceneUndoRedoManager;
import com.jme3.gde.materials.JMEMaterialDataObject;
import com.jme3.gde.materials.multiview.MaterialOpenSupport;
import com.jme3.gde.scenecomposer.OpenSceneComposer;
import com.jme3.scene.Node;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import java.awt.Component;
import java.awt.Container;
import java.awt.EventQueue;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.swing.JCheckBox;
import javax.swing.text.AbstractDocument;
import javax.swing.text.Document;
import org.openide.LifecycleManager;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.modules.ModuleInstall;
import org.openide.modules.Places;
import org.openide.util.Lookup;
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;

/** Test-only module loaded into a dedicated user directory by run.ps1. */
public final class Probe extends ModuleInstall {
    @Override public void restored() {
        WindowManager.getDefault().invokeWhenUIReady(() ->
            Thread.ofPlatform().daemon().start(this::runTests));
    }

    private void runTests() {
        Thread.currentThread().setContextClassLoader(Lookup.getDefault().lookup(ClassLoader.class));
        Path profile = Places.getUserDirectory().toPath();
        try (var report = new PrintWriter(Files.newBufferedWriter(profile.resolve("regression.log")), true)) {
            try {
                if(System.getProperty("jme.qa.previous")!=null) {
                    DistributionProbe.run(report);
                    Files.createFile(profile.resolve("distribution-finished-"+java.util.UUID.randomUUID()));
                    return;
                }
                var root = Files.createDirectory(profile.resolve("assets"));
                BinaryExporter.getInstance().save(new Node("Scene"), root.resolve("Scene.j3o").toFile());
                var folder = FileUtil.toFileObject(FileUtil.normalizeFile(root.toFile()));
                folder.createData(".qa-scene-project");
                var manager = org.netbeans.api.project.ProjectManager.getDefault().findProject(folder).getLookup().lookup(ProjectAssetManager.class);
                var scene = (BinaryModelDataObject) DataObject.find(folder.getFileObject("Scene.j3o"));
                var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:"+Integer.getInteger("jme.mcp.port",8765))
                        .httpRequestCustomizer((builder, method, uri, body, ctx) ->
                                builder.header("Authorization", "Bearer " + System.getenv("JME_MCP_TOKEN"))).build();
                var app = edt(SceneApplication::getApplication);
                // A native canvas starts rendering only once the viewer is displayable.
                if (app.getContext() instanceof com.jme3.system.JmeCanvasContext) edt(() -> {
                    var viewer = com.jme3.gde.core.sceneviewer.SceneViewerTopComponent.findInstance();
                    viewer.open();
                    viewer.requestActive();
                    return null;
                });
                app.enqueue(() -> true).get(15, TimeUnit.SECONDS);
                openScene(app, scene);
                // A fresh installation and port recovery can complete after the graphical editor opens.
                await(()->{
                    var connection=(java.net.HttpURLConnection)java.net.URI.create("http://127.0.0.1:"+Integer.getInteger("jme.mcp.port",8765)+"/mcp").toURL().openConnection();
                    try {
                        connection.setConnectTimeout(250);connection.setReadTimeout(300);
                        return connection.getResponseCode()==401;
                    } catch(java.io.IOException unavailable){return false;}
                    finally{connection.disconnect();}
                },"MCP startup");
                try (var client = McpClient.sync(transport).requestTimeout(java.time.Duration.ofSeconds(100)).build()) {
                    client.initialize();
                    String viewport = app.getContext().getClass().getName();
                    report.println("Viewport " + viewport + ", Java " + System.getProperty("java.version")
                            + ", OS " + System.getProperty("os.name"));
                    boolean canvas = org.openide.util.NbPreferences.forModule(com.jme3.gde.core.Installer.class)
                            .getBoolean("use_lwjgl_canvas",false);
                    check(canvas ? app.getContext() instanceof com.jme3.system.JmeCanvasContext
                            : app.getContext() instanceof com.jme3.system.awt.AwtPanelsContext, "Selected viewport backend");
                    for (var type : List.of(NewGeometryAction.class, NewSpatialAction.class, NewControlAction.class, ToolAction.class)) {
                        var providers = edt(() -> Lookup.getDefault().lookupAll(type).stream()
                                .map(p -> p.getClass().getSimpleName()).sorted().toList());
                        report.println(type.getSimpleName() + " " + providers);
                    }
                    if(System.getProperty("jme.qa.verifyObservatory")!=null) {
                        ObservatoryProbe.verifyPublished(client,Path.of(System.getProperty("jme.qa.verifyObservatory")));
                        report.println("PASS PUBLISHED OBSERVATORY");
                        return;
                    }
                    if(Boolean.getBoolean("jme.qa.materialMapsOnly")){
                        testMaterialMaps(client,root,manager,report);
                        report.println("PASS MATERIAL MAPS");
                        return;
                    }
                    if(Boolean.getBoolean("jme.qa.materialDocumentsOnly")){
                        testMaterialDocuments(client,root,manager,report);
                        report.println("PASS MATERIAL DOCUMENTS");
                        return;
                    }
                    if(Boolean.getBoolean("jme.qa.terrainDocumentsOnly")){
                        TerrainDocumentProbe.run(client,app,manager,root,report);
                        report.println("PASS TERRAIN DOCUMENTS");
                        return;
                    }
                    if(Boolean.getBoolean("jme.qa.terrainAcceptance")) {
                        testTerrain(client,app,root,manager,report);
                        TerrainDocumentProbe.acceptance(client,app,manager,profile,report);
                        report.println("PASS TERRAIN ACCEPTANCE");
                        return;
                    }
                    if(Boolean.getBoolean("jme.qa.terrainOnly")){
                        testTerrain(client, app, root, manager, report);
                        report.println("PASS TERRAIN EDITOR");
                        return;
                    }
                    if(Boolean.getBoolean("jme.qa.materialOnly")){
                        testMaterial(client,root,manager,report);
                        report.println("PASS MATERIAL EDITOR");
                        return;
                    }
                    if(Boolean.getBoolean("jme.qa.observatory")) {
                        ObservatoryProbe.run(client,manager,root,profile,report);
                    }
                    if(Boolean.getBoolean("jme.qa.reliabilityOnly")) {
                        ReliabilityProbe.run(client,app,manager,root,report);
                        if(Boolean.getBoolean("jme.qa.clients")) {
                            call(client,"create_scene",Map.of("project",manager.getAssetFolder().getPath(),"asset","Clients.j3o"));
                            Files.createFile(profile.resolve("clients.ready"));
                            long until=System.nanoTime()+TimeUnit.MINUTES.toNanos(12);
                            while(!Files.exists(profile.resolve("clients.done")) && System.nanoTime()<until) Thread.sleep(100);
                            var persisted=(Node)manager.loadModel("Clients.j3o");
                            check(persisted.getChild("CodexAcceptance")!=null && persisted.getChild("ClaudeAcceptance")!=null,"Both CLI edits on disk");
                        }
                        report.println("PASS RELIABILITY");
                        return;
                    }
                    if (!Boolean.getBoolean("jme.qa.processingOnly")) {
                    if (!Boolean.getBoolean("jme.qa.mediaOnly")) {
                        ConstructionProbe.run(client,app,manager,root,report);
                        testScene(client, app, scene, manager, report);
                        testViewport(client, app, scene, report);
                        testGeometryAssets(client,app,scene,root,manager,report);
                        testControls(client,app,scene,manager,report);
                    }
                    testMedia(client,app,scene,manager,report);
                    testAnimation(client,app,scene,manager,report);
                    if (!Boolean.getBoolean("jme.qa.mediaOnly")) testAcceptance(client,app,scene,manager,profile,report);
                    }
                    if (!Boolean.getBoolean("jme.qa.mediaOnly")) ProcessingProbe.run(client,app,manager,root,report);
                    if (!Boolean.getBoolean("jme.qa.processingOnly") && !Boolean.getBoolean("jme.qa.sceneComposerOnly")) {
                        testMaterial(client, root, manager, report);
                        testTerrain(client, app, root, manager, report);
                    }
                    if(!Boolean.getBoolean("jme.qa.processingOnly") && !Boolean.getBoolean("jme.qa.mediaOnly")){
                        ReliabilityProbe.run(client,app,manager,root,report);
                        var expected=new java.util.TreeSet<String>();
                        client.listTools().tools().forEach(t->expected.add(t.name()));
                        if(Boolean.getBoolean("jme.qa.sceneComposerOnly")) expected.removeAll(List.of("set_material_vector","set_material_texture","list_material_textures","list_material_documents","open_material","create_material","save_material","save_material_as","close_material","rename_material","change_material_definition","reset_material_parameter","get_active_material","set_material_color","set_material_scalar","get_active_terrain","open_terrain","sample_terrain_heights","sculpt_terrain","get_terrain_history","undo_terrain","redo_terrain","set_terrain_layer","remove_terrain_layer","select_terrain_layer","set_terrain_surface","paint_terrain","save_terrain","create_terrain","close_terrain","rename_terrain","set_terrain_lod","generate_terrain_entropy","add_terrain_sky"));
                        if(Boolean.getBoolean("jme.qa.sceneComposerOnly")) expected.removeAll(List.of("set_material_render_state","get_material_preview","set_material_preview","capture_material_preview"));
                        if(Boolean.getBoolean("jme.qa.sceneComposerOnly")) expected.removeAll(MaterialWorkflowProbe.TOOLS);
                        var missing=new java.util.TreeSet<>(expected);missing.removeAll(successful);
                        report.println("Successful MCP tools ("+successful.size()+"): "+successful);
                        check(missing.isEmpty(),"Tools without a successful acceptance call "+missing);
                    }
                } finally {
                    // This disposable scene must not open a save dialog on a failed assertion.
                    edt(() -> {
                        scene.setModified(false);
                        var active=app.getCurrentSceneRequest();
                        if (active!=null && active.getDataObject()!=null) active.getDataObject().setModified(false);
                        return null;
                    });
                }
                report.println(Boolean.getBoolean("jme.qa.processingOnly") ? "PASS PROCESSING" : Boolean.getBoolean("jme.qa.mediaOnly") ? "PASS MEDIA AND ANIMATION" :
                        Boolean.getBoolean("jme.qa.sceneComposerOnly") ? "PASS SCENE COMPOSER" : "PASS ALL");
            } catch (Throwable ex) {
                ex.printStackTrace(report);
                report.println("FAIL");
            }
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        } finally {
            EventQueue.invokeLater(() -> LifecycleManager.getDefault().exit());
        }
    }

    private static void testScene(McpSyncClient client, SceneApplication app, BinaryModelDataObject scene,
            ProjectAssetManager manager, PrintWriter report) throws Exception {
        check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("get_active_material", Map.of())).isError()),
                "Material inspection requires an active material editor");
        var id = call(client, "create_primitive", Map.of("name", "Regression box", "shape", "box")).get("id");
        call(client, "transform_object", Map.of("id", id, "translation", List.of(1, 2, 3)));
        var undo = Lookup.getDefault().lookup(SceneUndoRedoManager.class);
        edt(() -> { undo.undo(); return null; });
        check(position(client).equals(List.of(0.0, 0.0, 0.0)), "Undo restores original translation");
        edt(() -> { undo.redo(); return null; });
        check(position(client).equals(List.of(1.0, 2.0, 3.0)), "Redo restores edited translation");
        call(client, "save_scene", Map.of());
        check(!scene.isModified(), "Saved document is clean");
        scene.closeAsset();
        manager.clearCache();
        openScene(app, scene);
        check(position(client).equals(List.of(1.0, 2.0, 3.0)), "Saved translation survives reopening");
        var tree = call(client, "get_scene_tree", Map.of());
        var box = ((Map<?,?>)((List<?>) tree.get("children")).getFirst()).get("id");
        var group = call(client, "create_node", Map.of("name","Group")).get("id");
        call(client, "select_object", Map.of("id", group));
        await(() -> edt(() -> {
            var nodes = com.jme3.gde.core.sceneviewer.SceneViewerTopComponent.findInstance().getActivatedNodes();
            return nodes != null && nodes.length == 1
                    && "Group".equals(nodes[0].getLookup().lookup(com.jme3.scene.Spatial.class).getName());
        }), "Native viewer selection");
        check(List.of(group).equals(call(client, "get_selection", Map.of()).get("ids")), "Scene Explorer selection");
        call(client, "reparent_object", Map.of("id", box, "parent", group));
        var copy = call(client, "duplicate_object", Map.of("id", box)).get("id");
        check(!copy.equals(box), "Clone has its own identity");
        call(client, "reparent_object", Map.of("id", copy, "parent", group, "index", 0));
        check(copy.equals(groupChildren(client).getFirst().get("id")), "Sibling reordered");
        check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("reparent_object",
                Map.of("id", group, "parent", group))).isError()), "Cycle rejected");
        edt(() -> { undo.undo(); return null; });
        check(box.equals(groupChildren(client).getFirst().get("id")), "Undo restores sibling index");
        edt(() -> { undo.undo(); undo.undo(); return null; });
        var restored = (List<?>) call(client, "get_scene_tree", Map.of()).get("children");
        check(box.equals(((Map<?,?>) restored.getFirst()).get("id")), "Undo restores original parent and index");
        edt(() -> { undo.redo(); undo.redo(); undo.redo(); return null; });
        call(client, "save_scene", Map.of());
        scene.closeAsset();
        manager.clearCache();
        openScene(app, scene);
        var persisted = groupChildren(client);
        check(persisted.size() == 2 && List.of(2.0,2.0,4.0).equals(persisted.getFirst().get("translation"))
                && List.of(1.0,2.0,3.0).equals(persisted.getLast().get("translation")), "Saved hierarchy and local transforms");
        var target = persisted.getFirst().get("id");
        var props = Map.<String,Object>of("id", target);
        call(client, "rename_object", Map.of("id", target, "name", "Lamp"));
        check("Lamp".equals(groupChildren(client).getFirst().get("name")), "Renamed nested geometry");
        edt(() -> { undo.undo(); return null; });
        check("Regression box".equals(groupChildren(client).getFirst().get("name")), "Rename undo");
        edt(() -> { undo.redo(); return null; });
        call(client, "set_user_data", Map.of("id",target,"key","price","type","Long","value","9007199254740993"));
        call(client, "remove_user_data", Map.of("id",target,"key","price"));
        check(((Map<?,?>)call(client,"get_object_properties",props).get("userData")).isEmpty(),"Metadata removed");
        edt(() -> { undo.undo(); return null; });
        var light = call(client,"add_light",Map.of("id",target,"type","point","name","Bulb","radius",3)).get("id");
        var key = Map.<String,Object>of("id",target,"lightId",light);
        call(client,"update_light",Map.of("id",target,"lightId",light,"radius",8,"color",List.of(1,.5,0)));
        check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("update_light",
                Map.of("id",target,"lightId",light,"radius",17,"direction",List.of(1,0,0)))).isError()),"Reject incompatible light edit");
        call(client,"remove_light",key);
        check(((List<?>)call(client,"get_object_properties",props).get("lights")).isEmpty(),"Light detached");
        edt(() -> { undo.undo(); undo.undo(); return null; });
        check(Double.valueOf(3).equals(firstLight(call(client,"get_object_properties",props)).get("radius")),"Light edit undone");
        edt(() -> { undo.redo(); return null; });
        call(client,"save_scene",Map.of());
        scene.closeAsset();
        manager.clearCache();
        openScene(app,scene);
        var reopened = groupChildren(client);
        var details = call(client,"get_object_properties", Map.of("id",reopened.getFirst().get("id")));
        check("Lamp".equals(details.get("name")) && "Regression box".equals(reopened.getLast().get("name")),"Independent names persisted");
        var price = ((Map<?,?>)details.get("userData")).get("price");
        check(Map.of("type","Long","value","9007199254740993","editable",true).equals(price),"Exact metadata survived reopening");
        var bulb = firstLight(details);
        check(Double.valueOf(8).equals(bulb.get("radius")) && List.of(1.0,.5,0.0).equals(bulb.get("color")), "Light persisted");
        var sibling = reopened.getLast().get("id");
        for (String kind : List.of("ambient","directional","spot")) {
            var args = new java.util.HashMap<String,Object>(Map.of("id",sibling,"type",kind,"name","Fill","enabled",false));
            if (!kind.equals("ambient")) args.put("direction",List.of(0,-2,0));
            if (kind.equals("spot")) {
                args.put("innerAngle",.2);
                args.put("outerAngle",.5);
            }
            var created = call(client,"add_light",args).get("id");
            if (kind.equals("spot")) {
                call(client,"select_object",Map.of("id",sibling,"lightId",created));
                await(() -> edt(() -> {
                    var selected=com.jme3.gde.core.sceneviewer.SceneViewerTopComponent.findInstance().getActivatedNodes();
                    return selected!=null && selected.length==1 && selected[0].getLookup().lookup(com.jme3.light.SpotLight.class)!=null;
                }),"Native spotlight selected");
            }
            var snapshot=((List<?>)call(client,"get_object_properties",Map.of("id",sibling)).get("lights")).stream()
                    .map(v -> (Map<?,?>)v).filter(v -> created.equals(v.get("lightId"))).findFirst().orElseThrow();
            check(kind.equals(snapshot.get("type")) && Boolean.FALSE.equals(snapshot.get("enabled")), "Typed " + kind);
            if (!kind.equals("ambient")) check(List.of(0.0,-1.0,0.0).equals(snapshot.get("direction")), "Normalized direction");
            if (kind.equals("spot")) check(Double.valueOf(.5).equals(snapshot.get("outerAngle")), "Spot cone");
        }
        call(client,"save_scene",Map.of());
        scene.closeAsset();
        manager.clearCache();
        openScene(app,scene);
        var savedSibling=groupChildren(client).getLast().get("id");
        var fills=(List<?>)call(client,"get_object_properties",Map.of("id",savedSibling)).get("lights");
        check(fills.size()==3,"Three fill light types persisted");
        for (var entry:fills) {
            var savedLight=(Map<?,?>)entry;
            check("Fill".equals(savedLight.get("name")),"Fill light name persisted");
            if ("spot".equals(savedLight.get("type"))) check(Double.valueOf(.5).equals(savedLight.get("outerAngle")),"Spot cone persisted");
            if (!"ambient".equals(savedLight.get("type"))) check(List.of(0.,-1.,0.).equals(savedLight.get("direction")),"Direction persisted");
            call(client,"remove_light",Map.of("id",savedSibling,"lightId",savedLight.get("lightId")));
        }
        call(client,"save_scene",Map.of());
        report.println("PASS Scene Composer names, typed user data, attached point light, validation, undo/redo and reopen");
        report.println("PASS Scene Composer selection, grouping, duplication, reparent, sibling order, undo/redo and reopen");
        report.println("PASS Scene Composer create, transform, undo, redo, save and reopen");
    }

    private static Map<?,?> firstLight(Map<?,?> details) {
        var lights = (List<?>)details.get("lights");
        check(lights.size() == 1, "Expected exactly one local light");
        return (Map<?,?>)lights.getFirst();
    }

    private static List<Map<?,?>> groupChildren(McpSyncClient client) throws Exception {
        var root = call(client, "get_scene_tree", Map.of());
        var groups = (List<?>) root.get("children");
        check(groups.size() == 1, "Expected grouped scene");
        var group = (Map<?,?>) groups.getFirst();
        check("Group".equals(group.get("name")), "Expected Group");
        return ((List<?>) group.get("children")).stream().<Map<?,?>>map(item -> (Map<?,?>) item).toList();
    }

    private static List<?> position(McpSyncClient client) throws Exception {
        var children = (List<?>) call(client, "get_scene_tree", Map.of()).get("children");
        check(children.size() == 1, "Expected exactly one scene child");
        var child = (Map<?, ?>) children.getFirst();
        check("Regression box".equals(child.get("name")), "Expected the persisted primitive");
        return (List<?>) child.get("translation");
    }

    static void openScene(SceneApplication app, BinaryModelDataObject scene) throws Exception {
        var previous = edt(app::getCurrentSceneRequest);
        edt(() -> { new OpenSceneComposer(scene).actionPerformed(null); return null; });
        await(() -> {
            var current = edt(app::getCurrentSceneRequest);
            return current != null && previous != current && current.getDataObject() == scene
                    && app.enqueue(current::isDisplayed).get(5, TimeUnit.SECONDS);
        }, "Scene Composer did not open fixture");
    }

    private static void testTerrain(McpSyncClient client, SceneApplication app, Path root,
            ProjectAssetManager manager, PrintWriter report) throws Exception {
        check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("get_active_terrain", Map.of())).isError()),
                "Terrain inspection requires the native Terrain Editor");
        var path = root.resolve("Landscape.j3o");
        var png = root.resolve("Soil.png");
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(4, 4,
                java.awt.image.BufferedImage.TYPE_INT_ARGB), "png", png.toFile());
        FileUtil.refreshFor(png.toFile());
        var heights = new float[17 * 17];
        for (int i=0; i<heights.length; i++) heights[i]=i;
        var terrain = new com.jme3.terrain.geomipmap.TerrainQuad("Hills", 9, 17, heights);
        terrain.setLocalTranslation(19,5,-12);
        terrain.setLocalScale(2,3,4);
        var material = new com.jme3.material.Material(manager, "Common/MatDefs/Terrain/TerrainLighting.j3md");
        var texture = manager.loadTexture("Soil.png");
        var alphaImage=new java.awt.image.BufferedImage(32,32,java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<32;y++) for(int x=0;x<32;x++) alphaImage.setRGB(x,y,0x40506070+y*256+x);
        for(int i=0;i<3;i++) {
            var alpha=root.resolve("Blend"+i+".png");
            javax.imageio.ImageIO.write(alphaImage,"png",alpha.toFile());
            FileUtil.refreshFor(alpha.toFile());
            if(i==0) material.setTexture("AlphaMap",manager.loadTexture(new com.jme3.asset.TextureKey("Blend0.png",true)));
        }
        material.setTexture("DiffuseMap", texture);
        material.setFloat("DiffuseMap_0_scale", 4f);
        terrain.setMaterial(material);
        var parent = new Node("Landscape");
        var nested = new Node("Group");
        parent.attachChild(nested);
        nested.attachChild(terrain);
        var second = new com.jme3.terrain.geomipmap.TerrainQuad("Hills",9,17,new float[289]);
        second.setMaterial(material);
        parent.attachChild(second);
        BinaryExporter.getInstance().save(parent, path.toFile());
        var original = Files.readAllBytes(path);
        FileUtil.refreshFor(path.toFile());
        var data = (BinaryModelDataObject) DataObject.find(FileUtil.toFileObject(path.toFile()));
        data.getLookupContents().add(manager);
        var project = manager.getAssetFolder().getPath();
        var ide = org.netbeans.api.project.ui.OpenProjects.getDefault();
        var fixture = org.netbeans.api.project.ProjectManager.getDefault().findProject(manager.getAssetFolder());
        ide.open(new org.netbeans.api.project.Project[]{fixture},false);
        ide.openProjects().get(15,TimeUnit.SECONDS);
        var previous = edt(app::getCurrentSceneRequest);
        BinaryExporter.getInstance().save(new Node("Empty"), root.resolve("EmptyTerrain.j3o").toFile());
        check(Boolean.TRUE.equals(invoke(client,new CallToolRequest("open_terrain",Map.of("project",project,"asset","EmptyTerrain.j3o"))).isError()),"Reject a scene without terrain");
        check(edt(app::getCurrentSceneRequest)==previous,"Rejected terrain preserved active editor");
        if (previous != null) {
            var doc = previous.getDataObject();
            edt(()->{doc.setModified(true);return null;});
            check(Boolean.TRUE.equals(invoke(client,new CallToolRequest("open_terrain",Map.of("project",project,"asset","Landscape.j3o"))).isError()),"Guard unsaved document");
            check(doc.isModified() && edt(app::getCurrentSceneRequest)==previous,"Preserve dirty source");
            edt(()->{doc.setModified(false);return null;});
        }
        call(client,"open_terrain",Map.of("project",project,"asset","Landscape.j3o"));
        await(() -> {
            var current = edt(app::getCurrentSceneRequest);
            return current != null && current.getDataObject() == data
                    && app.enqueue(current::isDisplayed).get(5, TimeUnit.SECONDS);
        }, "Terrain Editor did not open fixture");
        var result = call(client, "get_active_terrain", Map.of());
        check("Landscape.j3o".equals(result.get("asset")) && "Hills".equals(result.get("name"))
                && Integer.valueOf(17).equals(result.get("size")), "Terrain identity and size: " + result);
        var active = edt(app::getCurrentSceneRequest);
        call(client,"open_terrain",Map.of("asset","Landscape.j3o"));
        check(active == edt(app::getCurrentSceneRequest),"Reopening active terrain keeps native session");
        check(Integer.valueOf(9).equals(result.get("patchSize")) && List.of(0,0).equals(result.get("childIndices")),"Patch and hierarchy");
        check(List.of(19.0,5.0,-12.0).equals(result.get("worldTranslation"))
                && List.of(2.0,3.0,4.0).equals(result.get("worldScale")), "World transform: " + result);
        var samples = (List<?>)call(client,"sample_terrain_heights",Map.of("points",List.of(List.of(16,16),List.of(8,8),List.of(3,5),List.of(0,0)))).get("samples");
        int[] expected={288,144,88,0};
        for(int i=0;i<expected.length;i++)
            check(((Number)((Map<?,?>)samples.get(i)).get("height")).floatValue()==expected[i],"Grid height " + samples);
        for(var invalid:List.of(List.of(17,0),List.of(0,-1),List.of(1.5,2)))
            check(Boolean.TRUE.equals(invoke(client,new CallToolRequest("sample_terrain_heights",Map.of("points",List.of(invalid)))).isError()),"Reject invalid grid index");
        var layers = (List<?>) result.get("layers");
        check(layers.size() == 1, "Expected one active terrain texture layer");
        var layer = (Map<?,?>) layers.getFirst();
        check(Integer.valueOf(0).equals(layer.get("index")) && "Soil.png".equals(layer.get("diffuse"))
                && layer.get("normal") == null && Double.valueOf(4).equals(layer.get("scale")), "Terrain layer: " + layer);
        check(!data.isModified() && java.util.Arrays.equals(original, Files.readAllBytes(path)), "Read-only terrain");
        testSculpt(client,app,data,project,report);
        testTerrainPaint(client,app,data,root,project,report);
        TerrainDocumentProbe.run(client,app,manager,root,report);
        report.println("PASS Terrain Editor native open, document guards, hierarchy, transformed grid samples, layers and read-only inspection");
    }
    private static byte[][] blendBytes(SceneApplication app) throws Exception {
        return app.enqueue(()->{
            var node=(Node)app.getCurrentSceneRequest().getRootNode();
            var terrain=(com.jme3.terrain.geomipmap.TerrainQuad)((Node)node.getChild(0)).getChild(0);
            byte[][] result=new byte[3][];
            for(int i=0;i<3;i++) {
                var tex=terrain.getMaterial().getTextureParam(i==0?"AlphaMap":"AlphaMap_"+i);
                var img=tex.getTextureValue().getImage();
                var buf=img.getData(0); result[i]=new byte[img.getWidth()*img.getHeight()*4];
                for(int j=0;j<result[i].length;j++) result[i][j]=buf.get((j/4)*4+(img.getFormat()==com.jme3.texture.Image.Format.ABGR8 ? 3-j%4 : j%4));
            }
            return result;
        }).get(10,TimeUnit.SECONDS);
    }

    private static void testTerrainPaint(McpSyncClient client,SceneApplication app,BinaryModelDataObject doc,
            Path root,String project,PrintWriter report) throws Exception {
        for(int i=1;i<12;i++){
            var args=new java.util.HashMap<String,Object>(Map.of("layer",i,"diffuse","Soil.png","scale",5));
            if(i==4 || i==8) args.put("alpha","Blend"+i/4+".png");
            call(client,"set_terrain_layer",args);
        }
        var normal=root.resolve("StoneNormal.png");
        Files.copy(root.resolve("Soil.png"),normal);FileUtil.refreshFor(normal.toFile());
        for(int slot:List.of(11,10,9)) {
            call(client,"set_terrain_layer",Map.of("layer",slot,"normal","StoneNormal.png","scale",12));
            app.enqueue(()->true).get(5,TimeUnit.SECONDS);
            if(slot!=9) call(client,"undo_terrain",Map.of());
        }
        var state=call(client,"get_active_terrain",Map.of());
        check(((List<?>)state.get("layers")).size()==12 && ((List<?>)state.get("blendMaps")).size()==3,"12 layers across 3 PNGs");
        check(Boolean.TRUE.equals(invoke(client,new CallToolRequest("set_terrain_layer",Map.of("layer",7,"normal","Soil.png"))).isError()),"Native sampler budget");
        var clear=new java.util.HashMap<String,Object>();clear.put("layer",9);clear.put("normal",null);
        call(client,"set_terrain_layer",clear);call(client,"undo_terrain",Map.of());
        call(client,"set_terrain_surface",Map.of("shininess",23,"triplanar",true));
        state=call(client,"get_active_terrain",Map.of());
        var layer=(Map<?,?>)((List<?>)state.get("layers")).get(9);
        check("StoneNormal.png".equals(layer.get("normal")) && Math.abs(((Number)layer.get("scale")).floatValue()-12f/17)<0.00001
                && Boolean.TRUE.equals(state.get("triplanar")),"Material state and converted scale");
        call(client,"undo_terrain",Map.of());call(client,"redo_terrain",Map.of());
        call(client,"select_terrain_layer",Map.of("layer",9));
        check(Integer.valueOf(9).equals(call(client,"get_active_terrain",Map.of()).get("selectedLayer")),"Native selected texture row");
        for(int i=0;i<12;i++) {
            for(String mode:List.of("paint","erase")) {
                var before=blendBytes(app);
                var args=Map.<String,Object>of("mode",mode,"layer",i,"points",List.of(List.of(6,11),List.of(7,11)),"radius",8,"strength",0.7);
                int changed=((Number)call(client,"paint_terrain",args).get("changedPixels")).intValue();
                var after=blendBytes(app); int count=0;
                for(int k=0;k<3;k++) for(int j=0;j<after[k].length;j++) if(before[k][j]!=after[k][j]) {
                    check(k==i/4 && j%4==i%4,"Unexpected map/channel "+i);
                    int delta=(after[k][j]&255)-(before[k][j]&255);
                    check(mode.equals("paint") ? delta>0 : delta<0,"Brush direction");count++;
                }
                check(count==changed && count>0,"Painted pixels");
                call(client,"undo_terrain",Map.of());check(java.util.Arrays.deepEquals(before,blendBytes(app)),"Exact pixel undo");
                call(client,"redo_terrain",Map.of());check(java.util.Arrays.deepEquals(after,blendBytes(app)),"Exact pixel redo");
            }
        }
        var before=blendBytes(app);
        var h=call(client,"get_terrain_history",Map.of());
        check(Boolean.TRUE.equals(invoke(client,new CallToolRequest("paint_terrain",Map.of("layer",11,"mode","paint","points",List.of(List.of(8,8),List.of(-1,5)),"radius",8,"strength",1))).isError())
                && java.util.Arrays.deepEquals(before,blendBytes(app)) && h.equals(call(client,"get_terrain_history",Map.of())),"Invalid stroke preserves pixels and history");
        call(client,"remove_terrain_layer",Map.of("layer",6));
        var removed=blendBytes(app);
        for(int j=2;j<removed[1].length;j+=4) check(removed[1][j]==0,"Removed layer channel");
        call(client,"select_terrain_layer",Map.of("layer",9));
        check(Integer.valueOf(9).equals(call(client,"get_active_terrain",Map.of()).get("selectedLayer")),"Sparse row maps to original slot");
        call(client,"undo_terrain",Map.of());check(java.util.Arrays.deepEquals(before,blendBytes(app)),"Removed layer restored");
        var invalid=Map.<String,Object>of("layer",9,"normal","missing-texture.png","scale",2);
        check(Boolean.TRUE.equals(invoke(client,new CallToolRequest("set_terrain_layer",invalid)).isError()),"Invalid texture rejected");
        call(client,"save_terrain",Map.of());check(!doc.isModified(),"Terrain save clears dirty document");
        for(int k=0;k<3;k++) {
            var png=javax.imageio.ImageIO.read(root.resolve("Blend"+k+".png").toFile());
            for(int y=0;y<32;y++) for(int x=0;x<32;x++) {
                int at=4*(y*32+x); var b=before[k];
                int argb=(b[at+3]<<24)|((b[at]&255)<<16)|((b[at+1]&255)<<8)|(b[at+2]&255);
                check(png.getRGB(x,k==0 ? 31-y : y)==argb,"Disk PNG channels/orientation");
            }
        }
        call(client,"open_scene",Map.of("project",project,"asset","Scene.j3o"));doc.closeAsset();
        call(client,"open_terrain",Map.of("project",project,"asset","Landscape.j3o"));
        check(java.util.Arrays.deepEquals(before,blendBytes(app)),"Three reopened PNGs");
        state=call(client,"get_active_terrain",Map.of());
        check(((Number)state.get("shininess")).floatValue()==23 && Boolean.TRUE.equals(state.get("triplanar"))
                && ((List<?>)state.get("layers")).size()==12,"Reopened material");
        var untouched=Files.readAllBytes(root.resolve("Blend0.png"));
        call(client,"paint_terrain",Map.of("mode","paint","layer",7,"points",List.of(List.of(15,4)),"radius",8,"strength",0.5));
        var pending=blendBytes(app);
        var required=root.resolve("Blend1.png");
        var moved=Files.move(required,root.resolve("Blend1.tmp.png"));
        try {
            check(Boolean.TRUE.equals(invoke(client,new CallToolRequest("save_terrain",Map.of())).isError()) && doc.isModified(),"Failed save retains edits");
        } finally {Files.move(moved,required);}
        edt(()->{
            var cookie=doc.getLookup().lookup(org.openide.cookies.SaveCookie.class);
            check(cookie!=null,"Native terrain save cookie available");
            cookie.save();
            return null;
        });
        check(!doc.isModified() && java.util.Arrays.equals(untouched,Files.readAllBytes(root.resolve("Blend0.png"))),"Native save preserved untouched PNG");
        call(client,"open_scene",Map.of("project",project,"asset","Scene.j3o"));doc.closeAsset();
        call(client,"open_terrain",Map.of("project",project,"asset","Landscape.j3o"));
        check(java.util.Arrays.deepEquals(pending,blendBytes(app)),"Retried native save persisted painted channel");
        report.println("PASS twelve layers, native paint/erase RGBA, exact history, material and three persisted PNGs");
    }

    private static float[] terrainHeights(SceneApplication app) throws Exception {
        return app.enqueue(() -> {
            var root=(Node)app.getCurrentSceneRequest().getRootNode();
            var group=(Node)root.getChild(0);
            var other=(com.jme3.terrain.geomipmap.TerrainQuad)root.getChild(1);
            for (float h:other.getHeightMap()) check(h==0,"Sibling terrain changed");
            return ((com.jme3.terrain.geomipmap.TerrainQuad)group.getChild(0)).getHeightMap().clone();
        }).get(10,TimeUnit.SECONDS);
    }

    private static void testSculpt(McpSyncClient client,SceneApplication app,BinaryModelDataObject doc,
            String project,PrintWriter report) throws Exception {
        for (String brush:List.of("raise","lower","level","smooth","rough","slope","level-marker","slope-soft")) {
            var before=terrainHeights(app);
            var args=new java.util.LinkedHashMap<String,Object>();
            args.put("brush",brush.split("-")[0]);
            args.put("radius",8); args.put("strength",0.75);
            args.put("points",List.of(List.of(8,8),List.of(9,8),List.of(8,8)));
            switch (brush) {
                case "level" -> {args.put("height",25); args.put("precise",true);}
                case "level-marker" -> args.put("reference",List.of(0,0));
                case "rough" -> {args.put("lacunarity",2.5); args.put("octaves",4); args.put("density",0.4);}
                case "slope","slope-soft" -> {
                    args.put("reference",List.of(4,4)); args.put("end",List.of(12,4));
                    args.put("precise",brush.equals("slope")); args.put("contain",true);
                }
            }
            var changed=call(client,"sculpt_terrain",args);
            var after=terrainHeights(app);
            int count=0;
            for(int i=0;i<before.length;i++) if(before[i]!=after[i]) count++;
            check(count>0 && ((Number)changed.get("changedVertices")).intValue()==count,"Changed vertices for "+brush);
            check(doc.isModified() && before[0]==after[0],"Dirty state and outside footprint");
            int center=8*17+8;
            if(brush.equals("raise")) check(after[center]>before[center],"Raised center");
            if(brush.equals("lower")) check(after[center]<before[center],"Lowered center");
            if(brush.equals("level")) check(after[center]==25,"Absolute raw height");
            if(brush.equals("slope")) check(after[center]==76,"Projected slope midpoint");
            var history=call(client,"get_terrain_history",Map.of());
            check(history.get("undoLabel").toString().contains(args.get("brush").toString()),"Native stroke label");
            call(client,"undo_terrain",Map.of());
            check(java.util.Arrays.equals(before,terrainHeights(app)),"Single undo restores entire grid for "+brush);
            call(client,"redo_terrain",Map.of());
            check(java.util.Arrays.equals(after,terrainHeights(app)),"Single redo restores entire grid for "+brush);
            var invalid=new java.util.HashMap<>(args);
            invalid.put("points",List.of(List.of(8,8),List.of(17,8)));
            check(Boolean.TRUE.equals(invoke(client,new CallToolRequest("sculpt_terrain",invalid)).isError())
                    && java.util.Arrays.equals(after,terrainHeights(app)),"Atomic rejection for "+brush);
            app.enqueue(()->{doc.saveAsset();return true;}).get(15,TimeUnit.SECONDS);
            call(client,"open_scene",Map.of("project",project,"asset","Scene.j3o"));
            check(Boolean.TRUE.equals(invoke(client,new CallToolRequest("undo_terrain",Map.of())).isError()),
                    "History requires the active Terrain Editor");
            doc.closeAsset();
            call(client,"open_terrain",Map.of("project",project,"asset","Landscape.j3o"));
            check(java.util.Arrays.equals(after,terrainHeights(app)),"Persisted and reopened "+brush);
            report.println("PASS "+brush+" stroke, exact undo/redo and saved terrain");
        }
        var original=terrainHeights(app);
        var edge=Map.<String,Object>of("brush","raise","radius",8,"strength",0.5,
                "points",List.of(List.of(0,0),List.of(16,16)));
        call(client,"sculpt_terrain",edge);
        var once=terrainHeights(app);
        check(once[0]>original[0] && once[288]>original[288],"Clipped edge stamps");
        call(client,"sculpt_terrain",edge);
        var twice=terrainHeights(app);
        call(client,"undo_terrain",Map.of());
        check(java.util.Arrays.equals(once,terrainHeights(app)),"Undo second stroke");
        var idle=call(client,"sculpt_terrain",Map.of("brush","level","points",List.of(List.of(8,8)),
                "height",0,"precise",true,"radius",0.1,"strength",1));
        check(Integer.valueOf(0).equals(idle.get("changedVertices")),"No-op stroke");
        call(client,"undo_terrain",Map.of());
        check(java.util.Arrays.equals(original,terrainHeights(app)),"Undo first stroke");
        call(client,"redo_terrain",Map.of());
        check(java.util.Arrays.equals(once,terrainHeights(app)),"Redo first stroke");
        call(client,"redo_terrain",Map.of());
        check(java.util.Arrays.equals(twice,terrainHeights(app)),"Redo second stroke across no-op");
        app.enqueue(()->{doc.saveAsset();return true;}).get(15,TimeUnit.SECONDS);
        report.println("PASS boundary strokes, ordered native history and no-op preserving redo");
    }

    private static void testViewport(McpSyncClient client, SceneApplication app, BinaryModelDataObject scene,
            PrintWriter report) throws Exception {
        var groups = (List<?>)call(client,"get_scene_tree",Map.of()).get("children");
        Object groupId = ((Map<?,?>)groups.getFirst()).get("id");
        call(client,"transform_object",Map.of("id",groupId,"translation",List.of(10,0,0),"scale",List.of(2,2,2)));
        call(client,"save_scene",Map.of());
        var history = Lookup.getDefault().lookup(SceneUndoRedoManager.class);
        String undoLabel = edt(history::getUndoPresentationName);
        var before = call(client,"get_viewport",Map.of());
        check(before.containsKey("options") && before.containsKey("camera"),"Viewport available");
        var disk = Files.readAllBytes(FileUtil.toFile(scene.getPrimaryFile()).toPath());
        var settings = Map.<String,Object>of("space","global","tool","move","grid",false,"selectionOutline",false,
                "snapScene",true,"snapGrid",true,"pickGeometry",true,"pickTerrain",true);
        var updated = call(client,"set_viewport_options",settings);
        check(settings.equals(updated.get("options")),"Toolbar controls applied");
        check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("set_viewport_options",
                Map.of("space","invalid","grid",true))).isError()),"Reject unknown transform space");
        check(settings.equals(call(client,"get_viewport",Map.of()).get("options")),"Rejected options leave toolbar unchanged");
        var nativeEditor = (com.jme3.gde.scenecomposer.SceneComposerTopComponent)edt(app::getCurrentSceneRequest).getRequester();
        check(edt(() -> hasComboSelection(nativeEditor,"Global")), "Swing toolbar shows Global");
        call(client,"set_scene_cursor",Map.of("position",List.of(2,3,4)));
        check(List.of(2.0,3.0,4.0).equals(call(client,"get_viewport",Map.of()).get("cursor")),"World cursor");
        var child = groupChildren(client).getFirst();
        call(client,"select_object",Map.of("id",child.get("id")));
        var snapped = call(client,"set_scene_cursor",Map.of("toSelection",true));
        check(List.of(14.0,4.0,8.0).equals(snapped.get("cursor")),"Cursor uses world coordinates under transformed parent");
        var params = Map.<String,Object>of("position",List.of(0,0,10),"lookAt",List.of(0,0,0),"projection","perspective",
                "near",0.5,"far",800,"fov",55);
        var camera = (Map<?,?>)call(client,"set_viewport_camera",params).get("camera");
        check(List.of(0.0,0.0,10.0).equals(camera.get("position")) && Double.valueOf(.5).equals(camera.get("near"))
                && Math.abs(((Number)camera.get("fov")).doubleValue()-55)<.001, "Camera pose and lens");
        check(app.enqueue(() -> app.getCamera().getDirection().distance(new com.jme3.math.Vector3f(0,0,-1)) < .001f)
                .get(5,TimeUnit.SECONDS),"Rendered camera direction");
        check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("set_viewport_camera",
                Map.of("near",900,"position",List.of(44,55,66)))).isError()),"Reject inverted clip planes");
        check(camera.equals(call(client,"get_viewport",Map.of()).get("camera")),"Rejected edit leaves camera unchanged");
        call(client,"set_viewport_camera",Map.of("view","top"));
        check(app.enqueue(() -> app.getCamera().getDirection().distance(new com.jme3.math.Vector3f(0,-1,0)) < .001f)
                .get(5,TimeUnit.SECONDS),"Native top view");
        call(client,"set_viewport_camera",Map.of("projection","orthographic"));
        check(app.enqueue(() -> app.getCamera().isParallelProjection()).get(5,TimeUnit.SECONDS),"Native orthographic projection");
        call(client,"set_viewport_camera",params);
        check(!scene.isModified() && java.util.Arrays.equals(disk,Files.readAllBytes(FileUtil.toFile(scene.getPrimaryFile()).toPath())),
                "Viewport edits preserve scene file and dirty state");
        check(undoLabel.equals(edt(history::getUndoPresentationName)),"Viewport preserves scene undo entry");
        report.println("PASS Scene Composer viewport, Swing toolbar, cursor selection, camera pose, lens, projection and clean document");
    }

    private static boolean hasComboSelection(Container parent,String value) {
        for (Component component : parent.getComponents()) {
            if (component instanceof javax.swing.JComboBox<?> box && value.equals(box.getSelectedItem())) return true;
            if (component instanceof Container child && hasComboSelection(child,value)) return true;
        }
        return false;
    }

    private static void testGeometryAssets(McpSyncClient client, SceneApplication app, BinaryModelDataObject scene,
            Path folder, ProjectAssetManager manager, PrintWriter report) throws Exception {
        var assets = manager.getAssetFolder();
        var request=edt(app::getCurrentSceneRequest);
        app.enqueue(() -> {
            var group=new Node("Sheet fixtures");
            var text=new com.jme3.font.BitmapText(manager.loadFont("Interface/Fonts/Default.fnt"));
            text.setName("Caption");
            text.setText("Initial");
            group.attachChild(text);
            var picture=new com.jme3.ui.Picture("Picture");
            picture.setMaterial(new com.jme3.material.Material(manager,"Common/MatDefs/Misc/Unshaded.j3md"));
            group.attachChild(picture);
            ((Node)request.getRootNode()).attachChild(group);
            return group;
        }).get(5,TimeUnit.SECONDS);
        edt(() -> { request.getJmeNode().refresh(true); return null; });
        var widgetNode=(Map<?,?>)((List<?>)call(client,"get_scene_tree",Map.of()).get("children")).getLast();
        var widgetsTree=(List<?>)widgetNode.get("children");
        var textId=((Map<?,?>)widgetsTree.getFirst()).get("id");
        var pictureId=((Map<?,?>)widgetsTree.getLast()).get("id");
        check(call(client,"get_property_sheet",Map.of("id",pictureId)).get("nodeType").toString().endsWith("JmePicture"),"Picture sheet");
        call(client,"set_bitmap_text",Map.of("id",textId,"text","Edited","color",List.of(.5,1,1,1)));
        check("Edited".equals(((Map<?,?>)call(client,"get_object_properties",Map.of("id",textId)).get("bitmapText")).get("text")),"BitmapText content");
        call(client,"undo_scene",Map.of());
        check("Initial".equals(((Map<?,?>)call(client,"get_object_properties",Map.of("id",textId)).get("bitmapText")).get("text")),"BitmapText undo");
        call(client,"redo_scene",Map.of());
        call(client,"save_scene",Map.of());
        scene.closeAsset();
        manager.clearCache();
        openScene(app,scene);
        widgetNode=(Map<?,?>)((List<?>)call(client,"get_scene_tree",Map.of()).get("children")).getLast();
        textId=((Map<?,?>)((List<?>)widgetNode.get("children")).getFirst()).get("id");
        var savedText=(Map<?,?>)call(client,"get_object_properties",Map.of("id",textId)).get("bitmapText");
        check("Edited".equals(savedText.get("text")) && List.of(.5,1.,1.,1.).equals(savedText.get("color")),"BitmapText content and color reopen");
        var textRequest=edt(app::getCurrentSceneRequest);
        await(() -> app.enqueue(() -> {
            var caption=(com.jme3.font.BitmapText)((Node)textRequest.getRootNode()).getChild("Caption");
            return caption.getFont().getPageSize()>0 && caption.getLineWidth()>0 && caption.getVertexCount()>0;
        }).get(5,TimeUnit.SECONDS),"Reloaded font produced glyph geometry");
        call(client,"set_bitmap_text",Map.of("id",textId,"text","Still editable"));
        call(client,"delete_object",Map.of("id",widgetNode.get("id")));
        try (var stream = assets.createData("Finish.j3m").getOutputStream()) {
            String source = "Material Finish : Common/MatDefs/Misc/Unshaded.j3md {\n MaterialParameters {\n Color : 0 1 0 1\n }\n}\n";
            stream.write(source.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        var model = folder.resolve("Furniture.j3o");
        try (var stream = assets.createData("Furniture.j3o").getOutputStream()) {
            BinaryExporter.getInstance().save(new Node("External"),stream);
        }
        var id = groupChildren(client).getFirst().get("id");
        var target = Map.<String,Object>of("id",id);
        call(client,"set_render_properties",Map.of("id",id,"shadowMode","Cast","queueBucket","Transparent","cullHint","Never"));
        check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("set_render_properties",
                Map.of("id",id,"shadowMode","Off","lodLevel",100))).isError()),"Reject invalid LOD atomically");
        call(client,"assign_material",Map.of("id",id,"asset","Finish.j3m"));
        var sheet=call(client,"get_property_sheet",target);
        check(sheet.get("nodeType").toString().endsWith("JmeGeometry") && sheet.get("sets").toString().contains("Local Translation"),"Native geometry sheet");
        call(client,"embed_material",target);
        check(call(client,"get_object_properties",target).get("materialAsset")==null,"Embedded material detached from external file");
        call(client,"undo_scene",Map.of());
        check("Finish.j3m".equals(call(client,"get_object_properties",target).get("materialAsset")),"Undo material embedding");
        var undo = Lookup.getDefault().lookup(SceneUndoRedoManager.class);
        edt(() -> { undo.undo(); return null; });
        check(call(client,"get_object_properties",target).get("materialAsset") == null,"Undo restores embedded material");
        edt(() -> { undo.redo(); return null; });
        check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("link_model",Map.of("asset","Scene.j3o"))).isError()),"Reject cyclic link");
        var mesh = new com.jme3.scene.shape.Box(1,1,1);
        var indices = mesh.getBuffer(com.jme3.scene.VertexBuffer.Type.Index);
        mesh.setLodLevels(new com.jme3.scene.VertexBuffer[]{indices,indices.clone()});
        var detailed = new com.jme3.scene.Geometry("Detailed",mesh);
        detailed.setMaterial(manager.loadMaterial("Finish.j3m"));
        try (var stream = manager.getAssetFolder().createData("Detailed.j3o").getOutputStream()) {
            BinaryExporter.getInstance().save(detailed,stream);
        }
        var lodId = call(client,"add_model",Map.of("asset","Detailed.j3o")).get("id");
        call(client,"set_render_properties",Map.of("id",lodId,"meshMode","Lines"));
        check("Lines".equals(((Map<?,?>)call(client,"get_object_properties",Map.of("id",lodId)).get("mesh")).get("mode")),"Local mesh topology");
        call(client,"undo_scene",Map.of());
        call(client,"set_render_properties",Map.of("id",lodId,"lodLevel",1));
        var lodMesh = (Map<?,?>)call(client,"get_object_properties",Map.of("id",lodId)).get("mesh");
        check(Integer.valueOf(1).equals(lodMesh.get("lodLevel")),"LOD selection on an indexed mesh");
        var link = call(client,"link_model",Map.of("asset","Furniture.j3o")).get("id");
        check(call(client,"get_scene_dependencies",Map.of()).get("references").toString().contains("Furniture.j3o"),"Live model reference");
        call(client,"replace_model_link",Map.of("id",link,"asset","Detailed.j3o"));
        check(List.of("Detailed.j3o").equals(call(client,"get_object_properties",Map.of("id",link)).get("linkedAssets")),"Repoint link");
        call(client,"undo_scene",Map.of());
        var tree = call(client,"get_scene_tree",Map.of());
        var linkNode = (Map<?,?>)((List<?>)tree.get("children")).getLast();
        var external = (Map<?,?>)((List<?>)linkNode.get("children")).getFirst();
        check(link.equals(linkNode.get("id")) && List.of("Furniture.j3o").equals(linkNode.get("linkedAssets")),"Native asset reference");
        check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("delete_object",Map.of("id",external.get("id")))).isError()),
                "Protect external model children");
        check(ConstructionProbe.rejected(client,"scene_batch",Map.of("action","cut","ids",List.of(external.get("id")))),
                "Batch cut protects linked content");
        var probeId = call(client,"bake_light_probe",Map.of("id",id,"name","Studio","radius",6,"position",List.of(1,2,3))).get("id");
        var lights = (List<?>)call(client,"get_object_properties",target).get("lights");
        var probe = (Map<?,?>)lights.getLast();
        check(Boolean.TRUE.equals(probe.get("ready")) && probeId.equals(probe.get("lightId")), "Native probe bake completed");
        call(client,"update_light",Map.of("id",id,"lightId",probeId,"areaType","OrientedBox","extents",List.of(2,3,4)));
        var area=(Map<?,?>)((List<?>)call(client,"get_object_properties",target).get("lights")).getLast();
        check("OrientedBox".equals(area.get("areaType")) && List.of(2.,3.,4.).equals(area.get("extents")),"Oriented probe extents");
        call(client,"undo_scene",Map.of());
        call(client,"bake_light_probe",Map.of("id",id,"lightId",probeId,"radius",8,"quality","high"));
        edt(() -> { undo.undo(); return null; });
        lights = (List<?>)call(client,"get_object_properties",target).get("lights");
        check(Double.valueOf(6).equals(((Map<?,?>)lights.getLast()).get("radius")),"Undo restores prior probe");
        edt(() -> { undo.redo(); return null; });
        call(client,"save_scene",Map.of());
        scene.closeAsset();
        BinaryExporter.getInstance().save(new Node("External changed"),model.toFile());
        manager.clearCache();
        openScene(app,scene);
        tree = call(client,"get_scene_tree",Map.of());
        var roots = (List<?>)tree.get("children");
        var group = (Map<?,?>)roots.getFirst();
        var geom = (Map<?,?>)((List<?>)group.get("children")).getFirst();
        var props = call(client,"get_object_properties",Map.of("id",geom.get("id")));
        check("Cast".equals(props.get("shadowMode")) && "Transparent".equals(props.get("queueBucket"))
                && "Finish.j3m".equals(props.get("materialAsset")), "Geometry properties and material reference persist");
        var savedProbe = (Map<?,?>)((List<?>)props.get("lights")).getLast();
        check(Boolean.TRUE.equals(savedProbe.get("ready")) && Double.valueOf(8).equals(savedProbe.get("radius")),"Baked probe survives reload");
        call(client,"update_light",Map.of("id",geom.get("id"),"lightId",savedProbe.get("lightId"),
                "areaType","OrientedBox","extents",List.of(2,3,4)));
        linkNode = (Map<?,?>)roots.getLast();
        external = (Map<?,?>)((List<?>)linkNode.get("children")).getFirst();
        check("External changed".equals(external.get("name")),"Reopened link resolves updated external asset");
        var moved=assets.getFileObject("Furniture.j3o");
        try (var lock=moved.lock()) { moved.rename(lock,"MovedFurniture","j3o"); }
        check(ConstructionProbe.rejected(client,"replace_model_link",Map.of("id",linkNode.get("id"),"asset","Furniture.j3o")),"Missing model rejected");
        call(client,"replace_model_link",Map.of("id",linkNode.get("id"),"asset","MovedFurniture.j3o"));
        call(client,"save_scene",Map.of());
        scene.closeAsset();
        manager.clearCache();
        openScene(app,scene);
        check(call(client,"get_scene_dependencies",Map.of()).get("references").toString().contains("MovedFurniture.j3o"),"Repaired reference survives reopen");
        var targetId=call(client,"get_scene_tree",Map.of()).get("id");
        var savedGroup=(Map<?,?>)((List<?>)call(client,"get_scene_tree",Map.of()).get("children")).getFirst();
        var savedOwner=(Map<?,?>)((List<?>)savedGroup.get("children")).getFirst();
        var reloadedLights=(List<?>)call(client,"get_object_properties",Map.of("id",savedOwner.get("id"))).get("lights");
        check(List.of(2.,3.,4.).equals(((Map<?,?>)reloadedLights.getLast()).get("extents")),"Oriented probe persists");
        var alternate=(BinaryModelDataObject)DataObject.find(moved);
        var pending=java.util.concurrent.CompletableFuture.supplyAsync(() -> Probe.invoke(client,new CallToolRequest(
                "bake_light_probe",Map.of("id",targetId,"position",List.of(11,12,13),"quality","high"))));
        await(() -> app.enqueue(() -> app.getStateManager().getState(com.jme3.environment.EnvironmentCamera.class)
                .getPosition().equals(new com.jme3.math.Vector3f(11,12,13))).get(5,TimeUnit.SECONDS),"Probe capture started");
        openScene(app,alternate);
        check(Boolean.TRUE.equals(pending.get(95,TimeUnit.SECONDS).isError()),"Scene switch rejects pending probe bake");
        check(!alternate.isModified() && !scene.isModified(),"Cancelled probe leaves both documents clean");
        openScene(app,scene);
        report.println("PASS Geometry properties, material assignment, external model reference and probe bake/rebake, undo and persistence");
    }

    private static List<?> controls(McpSyncClient client,Object id) throws Exception {
        return (List<?>)call(client,"get_object_properties",Map.of("id",id)).get("controls");
    }

    public static final class FixtureSettings implements com.jme3.export.Savable {
        private com.jme3.math.Vector2f offset=new com.jme3.math.Vector2f();
        public com.jme3.math.Vector2f getOffset() { return offset; }
        public void setOffset(com.jme3.math.Vector2f value) { offset=value; }
        public void read(com.jme3.export.JmeImporter in) throws java.io.IOException {
            offset=(com.jme3.math.Vector2f)in.getCapsule(this).readSavable("offset",new com.jme3.math.Vector2f());
        }
        public void write(com.jme3.export.JmeExporter out) throws java.io.IOException {
            out.getCapsule(this).write(offset,"offset",null);
        }
    }

    public static final class FixtureControl extends com.jme3.scene.control.AbstractControl {
        private FixtureSettings tuning=new FixtureSettings();
        public FixtureSettings getTuning() { return tuning; }
        public void setTuning(FixtureSettings value) { tuning=value; }
        private int score;
        public int getScore() { return score; }
        public void setScore(int value) { score=value; }
        @Override public void write(com.jme3.export.JmeExporter out) throws java.io.IOException {
            super.write(out);
            out.getCapsule(this).write(score,"score",0);
            out.getCapsule(this).write(tuning,"tuning",null);
        }
        @Override public void read(com.jme3.export.JmeImporter in) throws java.io.IOException {
            super.read(in);
            score=in.getCapsule(this).readInt("score",0);
            tuning=(FixtureSettings)in.getCapsule(this).readSavable("tuning",new FixtureSettings());
        }
        @Override protected void controlUpdate(float tpf) {}
        @Override protected void controlRender(com.jme3.renderer.RenderManager manager,com.jme3.renderer.ViewPort view) {}
    }

    private static void testControls(McpSyncClient client, SceneApplication app, BinaryModelDataObject scene,
            ProjectAssetManager manager, PrintWriter report) throws Exception {
        Object trigger=call(client,"create_node",Map.of("name","Trigger")).get("id");
        manager.addClassLoader(Probe.class.getClassLoader());
        check(ConstructionProbe.rejected(client,"add_scene_control",Map.of("id",trigger,"type","project","className","fixture.Missing")),"Missing project control");
        var projectControl=call(client,"add_scene_control",Map.of("id",trigger,"type","project","className",FixtureControl.class.getName())).get("id");
        call(client,"update_scene_control",Map.of("id",trigger,"controlId",projectControl,"enabled",false));
        call(client,"preview_controls",Map.of("id",trigger,"enabled",true));
        check(Boolean.TRUE.equals(((Map<?,?>)controls(client,trigger).getFirst()).get("enabled")),"Project control enabled on branch");
        call(client,"set_user_data",Map.of("id",trigger,"key","offset","type","Vector3f","value",List.of(1,2,3)));
        call(client,"set_project_property",Map.of("id",trigger,"controlId",projectControl,"property","score","value",7));
        call(client,"set_user_data",Map.of("id",trigger,"key","settings","type","Savable","value",FixtureControl.class.getName()));
        call(client,"set_project_property",Map.of("id",trigger,"key","settings","property","score","value",23));
        call(client,"set_project_property",Map.of("id",trigger,"key","settings","property","tuning.offset","value",List.of(2,3)));
        call(client,"set_user_data",Map.of("id",trigger,"key","tint","type","ColorRGBA","value",List.of(1,.5,.25,1)));
        call(client,"set_user_data",Map.of("id",trigger,"key","bounds","type","Savable","value","com.jme3.bounding.BoundingBox"));
        call(client,"set_project_property",Map.of("id",trigger,"key","bounds","property","xExtent","value",3.5));
        call(client,"undo_scene",Map.of());
        call(client,"redo_scene",Map.of());
        call(client,"remove_user_data",Map.of("id",trigger,"key","settings"));
        call(client,"undo_scene",Map.of());
        var ghost=call(client,"add_scene_control",Map.of("id",trigger,"type","ghost","halfExtents",List.of(2,2,2))).get("id");
        call(client,"update_scene_control",Map.of("id",trigger,"controlId",ghost,"collisionShape",Map.of("type","sphere","radius",2)));
        call(client,"transform_object",Map.of("id",trigger,"translation",List.of(100,17,0)));
        Object chassis=call(client,"create_node",Map.of("name","Chassis")).get("id");
        Object vehicle=call(client,"add_scene_control",Map.of("id",chassis,"type","vehicle","mass",80)).get("id");
        for (int x:List.of(-1,1)) for (int z:List.of(-1,1))
            call(client,"edit_vehicle_wheel",Map.of("id",chassis,"controlId",vehicle,"action","add","location",List.of(x,0,z),"front",z>0));
        call(client,"edit_vehicle_wheel",Map.of("id",chassis,"controlId",vehicle,"action","update","index",1,"radius",.75,"frictionSlip",2));
        call(client,"edit_vehicle_wheel",Map.of("id",chassis,"controlId",vehicle,"action","remove","index",1));
        call(client,"undo_scene",Map.of());
        call(client,"undo_scene",Map.of());
        var initialWheels=(List<?>)((Map<?,?>)controls(client,chassis).getFirst()).get("wheels");
        check(Double.valueOf(.5).equals(((Map<?,?>)initialWheels.get(1)).get("radius")),"Wheel edit undo after restoring middle wheel");
        call(client,"redo_scene",Map.of());
        call(client,"update_scene_control",Map.of("id",chassis,"controlId",vehicle,"suspensionStiffness",18,"boxHalfExtents",List.of(1,1,2)));
        Object preview=call(client,"add_scene_control",Map.of("id",chassis,"type","motionPath")).get("id");
        for (String action:List.of("show","hide","play","stop"))
            call(client,"preview_motion_path",Map.of("id",chassis,"controlId",preview,"action",action));
        call(client,"remove_scene_control",Map.of("id",chassis,"controlId",preview));
        Object floor = call(client,"create_primitive",Map.of("shape","box","name","Physics floor")).get("id");
        call(client,"transform_object",Map.of("id",floor,"translation",List.of(100,17,0)));
        Object floorBody=call(client,"add_scene_control",Map.of("id",floor,"type","rigidBody","mass",0,"collideWithGroups",3)).get("id");
        for (String shape:List.of("box","sphere","capsule","cone","cylinder","hull","mesh")) {
            var dimensions=new java.util.HashMap<String,Object>();
            dimensions.put("type",shape);
            if (shape.equals("box")) dimensions.put("halfExtents",List.of(1,1,1));
            if (List.of("sphere","capsule","cone","cylinder").contains(shape)) dimensions.put("radius",.5);
            if (List.of("capsule","cone","cylinder").contains(shape)) dimensions.put("height",2);
            call(client,"update_scene_control",Map.of("id",floor,"controlId",floorBody,"collisionShape",dimensions));
            var expected=shape.substring(0,1).toUpperCase(java.util.Locale.ROOT)+shape.substring(1)+"CollisionShape";
            check(expected.equals(((Map<?,?>)controls(client,floor).getFirst()).get("shape")),"Collision shape "+shape);
            call(client,"undo_scene",Map.of());
        }
        Object box = call(client,"create_primitive",Map.of("shape","box","name","Falling box")).get("id");
        call(client,"transform_object",Map.of("id",box,"translation",List.of(100,20,0)));
        Object body = call(client,"add_scene_control",Map.of("id",box,"type","rigidBody","mass",2,"friction",.25,"collisionGroup",2,"collideWithGroups",1)).get("id");
        check(ConstructionProbe.rejected(client,"update_scene_control",Map.of("id",box,"controlId",body,"collisionShape",Map.of("type","mesh"))),"Reject static mesh on dynamic body");
        call(client,"update_scene_control",Map.of("id",box,"controlId",body,"mass",0));
        call(client,"update_scene_control",Map.of("id",box,"controlId",body,"mass",2));
        check(body.equals(((Map<?,?>)controls(client,box).getFirst()).get("controlId")),"Control identity survives native body rebuild");
        call(client,"update_scene_control",Map.of("id",box,"controlId",body,"friction",.75,"linearDamping",.1));
        check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("update_scene_control",
                Map.of("id",box,"controlId",body,"friction",.33,"jumpSpeed",3))).isError()),"Reject incompatible properties");
        check(Double.valueOf(.75).equals(((Map<?,?>)controls(client,box).getFirst()).get("friction")),"Failed update preserves body");
        Object path = call(client,"add_scene_control",Map.of("id",box,"type","motionPath","waypoints",
                List.of(List.of(0,0,0),List.of(4,0,0)))).get("id");
        call(client,"reorder_scene_control",Map.of("id",box,"controlId",path,"index",0));
        check(path.equals(((Map<?,?>)controls(client,box).getFirst()).get("controlId")),"Control moved");
        call(client,"undo_scene",Map.of());
        call(client,"remove_scene_control",Map.of("id",box,"controlId",body));
        var undo = Lookup.getDefault().lookup(SceneUndoRedoManager.class);
        edt(() -> { undo.undo(); return null; });
        check(body.equals(((Map<?,?>)controls(client,box).getFirst()).get("controlId")),"Undo restores original control order");
        edt(() -> { undo.redo(); return null; });
        check(path.equals(((Map<?,?>)controls(client,box).getFirst()).get("controlId")),"Redo removes only requested control");
        edt(() -> { undo.undo(); return null; });
        Object actor = call(client,"create_node",Map.of("name","Actor")).get("id");
        call(client,"add_scene_control",Map.of("id",actor,"type","character","radius",.5,"height",1.5,"jumpSpeed",7));
        call(client,"save_scene",Map.of());
        check(Boolean.FALSE.equals(call(client,"get_physics_preview",Map.of()).get("enabled")),"Simulation initially off");
        try {
            call(client,"set_physics_preview",Map.of("enabled",true));
            check(ConstructionProbe.rejected(client,"edit_vehicle_wheel",Map.of("id",chassis,"controlId",vehicle,"action","remove","index",0)),
                    "Wheel topology is protected during simulation");
            var physicsRequest=edt(app::getCurrentSceneRequest);
            check(app.enqueue(() -> {
                var v=((Node)physicsRequest.getRootNode()).getChild("Chassis").getControl(com.jme3.bullet.control.VehicleControl.class);
                return v.getPhysicsSpace()!=null && v.getController().countWheels()==4;
            }).get(5,TimeUnit.SECONDS),"Bullet attached four native wheels");
            await(() -> ((Number)((Map<?,?>)controls(client,trigger).getLast()).get("overlapCount")).intValue()>0,"Ghost overlaps the floor");
            await(() -> {
                var t = (List<?>)call(client,"get_object_properties",Map.of("id",box)).get("worldTranslation");
                double height = ((Number)t.get(1)).doubleValue();
                return height > 17.98 && height < 18.02;
            },"Falling body reaches static floor");
            var request = edt(app::getCurrentSceneRequest);
            await(() -> app.enqueue(() -> {
                var node = ((Node)request.getRootNode()).getChild("Falling box");
                var bodyControl = node.getControl(com.jme3.bullet.control.RigidBodyControl.class);
                return Math.abs(node.getWorldTranslation().y-18)<.02 && Math.abs(bodyControl.getLinearVelocity(null).y)<.02;
            }).get(5,TimeUnit.SECONDS),"Static floor stops the body");
        } finally {
            call(client,"set_physics_preview",Map.of("enabled",false));
        }
        check(!scene.isModified(),"Toggling simulation does not dirty the document");
        call(client,"save_scene",Map.of());
        scene.closeAsset();
        manager.clearCache();
        openScene(app,scene);
        var roots = (List<?>)call(client,"get_scene_tree",Map.of()).get("children");
        var savedBox = (Map<?,?>)roots.get(roots.size()-2);
        var savedActor = (Map<?,?>)roots.getLast();
        var savedChassis=roots.stream().map(n -> (Map<?,?>)n).filter(n -> "Chassis".equals(n.get("name"))).findFirst().orElseThrow();
        check(Double.valueOf(80).equals(((Map<?,?>)controls(client,savedChassis.get("id")).getFirst()).get("mass")),"Vehicle survives reload");
        var wheels=(List<?>)((Map<?,?>)controls(client,savedChassis.get("id")).getFirst()).get("wheels");
        check(wheels.size()==4 && Double.valueOf(.75).equals(((Map<?,?>)wheels.get(1)).get("radius")) &&
                List.of(-1.,0.,1.).equals(((Map<?,?>)wheels.get(1)).get("location")),"Four editable wheels survive simulation and reload");
        var savedTrigger=roots.stream().map(n -> (Map<?,?>)n).filter(n -> "Trigger".equals(n.get("name"))).findFirst().orElseThrow();
        check(controls(client,savedTrigger.get("id")).stream().anyMatch(c -> FixtureControl.class.getName().equals(((Map<?,?>)c).get("class"))),"Project control reopens");
        var metadata=(Map<?,?>)call(client,"get_object_properties",Map.of("id",savedTrigger.get("id"))).get("userData");
        check(List.of(1.,2.,3.).equals(((Map<?,?>)metadata.get("offset")).get("value")),"Vector metadata reopens");
        var settings=(Map<?,?>)((Map<?,?>)metadata.get("settings")).get("projectProperties");
        check(Integer.valueOf(23).equals(((Map<?,?>)settings.get("score")).get("value")),"Typed project settings survive undo and reopen");
        var nested=(Map<?,?>)call(client,"get_object_properties",Map.of("id",savedTrigger.get("id"),"key","settings","property","tuning")).get("projectProperties");
        check(List.of(2.,3.).equals(((Map<?,?>)nested.get("offset")).get("value")),"Nested project property survived reopen");
        check(List.of(1.,.5,.25,1.).equals(((Map<?,?>)metadata.get("tint")).get("value")),"Color metadata survived reopen");
        var bounds=(Map<?,?>)((Map<?,?>)metadata.get("bounds")).get("projectProperties");
        check(Double.valueOf(3.5).equals(((Map<?,?>)bounds.get("xExtent")).get("value")),"SDK bounding box survived undo, redo and reopen");
        var saved = controls(client,savedBox.get("id"));
        check(saved.size()==2 && Double.valueOf(2).equals(((Map<?,?>)saved.getFirst()).get("mass"))
                && Double.valueOf(.75).equals(((Map<?,?>)saved.getFirst()).get("friction")),"Saved body");
        check(((List<?>)((Map<?,?>)saved.getLast()).get("waypoints")).size()==2,"Saved motion path");
        check(Double.valueOf(7).equals(((Map<?,?>)controls(client,savedActor.get("id")).getFirst()).get("jumpSpeed")),"Saved character");
        report.println("PASS Scene Composer controls, rigid body simulation, character, motion path, validation, undo/redo and reopen");
    }

    public static class FixtureInfluencer extends com.jme3.effect.influencers.DefaultParticleInfluencer {
        private float spread;
        public float getSpread() { return spread; }
        public void setSpread(float value) { spread=value; }
        @Override public void write(com.jme3.export.JmeExporter ex) throws java.io.IOException {
            super.write(ex); ex.getCapsule(this).write(spread,"spread",0);
        }
        @Override public void read(com.jme3.export.JmeImporter im) throws java.io.IOException {
            super.read(im); spread=im.getCapsule(this).readFloat("spread",0);
        }
    }

    private static void testMedia(McpSyncClient client, SceneApplication app, BinaryModelDataObject scene,
            ProjectAssetManager manager, PrintWriter report) throws Exception {
        var wav = manager.getAssetFolder().createData("preview.wav");
        var format = new javax.sound.sampled.AudioFormat(22050,16,1,true,false);
        try (var out = wav.getOutputStream(); var stream = new javax.sound.sampled.AudioInputStream(
                new java.io.ByteArrayInputStream(new byte[44100]),format,22050)) {
            javax.sound.sampled.AudioSystem.write(stream,javax.sound.sampled.AudioFileFormat.Type.WAVE,out);
        }
        try (var in=Probe.class.getResourceAsStream("stereo-silence.ogg"); var out=manager.getAssetFolder().createData("stereo.ogg").getOutputStream()) {
            in.transferTo(out);
        }
        Object audio = call(client,"add_audio_node",Map.of("name","Ambient","asset","preview.wav")).get("id");
        call(client,"update_audio_node",Map.of("id",audio,"looping",true,"volume",.25,"pitch",1.5));
        call(client,"update_audio_node",Map.of("id",audio,"directional",true,"direction",List.of(0,0,-1),
                "innerAngle",60,"outerAngle",120,"velocity",List.of(1,0,0),"timeOffset",.25,"reverbEnabled",true,
                "dryFilter",Map.of("volume",.5,"highFreqVolume",.25),"reverbFilter",Map.of("volume",.75,"highFreqVolume",.5)));
        if(app.getAudioRenderer()!=null) call(client,"preview_audio",Map.of("id",audio,"action","play"));
        call(client,"replace_audio_clip",Map.of("id",audio,"asset","stereo.ogg"));
        var stereo=media(client,audio,"audio");
        check(Integer.valueOf(2).equals(stereo.get("channels")) && Boolean.FALSE.equals(stereo.get("positional")) && "Stopped".equals(stereo.get("status")),"Replace playing mono WAV with stereo OGG");
        if(app.getAudioRenderer()!=null) call(client,"preview_audio",Map.of("id",audio,"action","play"));
        call(client,"undo_scene",Map.of());
        check("preview.wav".equals(media(client,audio,"audio").get("asset")),"Clip undo restores WAV");
        call(client,"redo_scene",Map.of());
        call(client,"undo_scene",Map.of());
        Object emitter = call(client,"add_particle_emitter",Map.of("name","Sparks")).get("id");
        call(client,"update_particle_emitter",Map.of("id",emitter,"capacity",24,"rate",0,"gravity",List.of(0,-2,0),
                "startColor",List.of(1,.5,0,1),"lowLife",2,"highLife",4));
        var undo = Lookup.getDefault().lookup(SceneUndoRedoManager.class);
        edt(() -> { undo.undo(); return null; });
        check(Integer.valueOf(200).equals(media(client,emitter,"emitter").get("capacity")),"Undo emitter settings");
        edt(() -> { undo.redo(); return null; });
        check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("update_particle_emitter",
                Map.of("id",emitter,"lowLife",5,"capacity",9))).isError()),"Reject inverted lifetime");
        call(client,"save_scene",Map.of());
        check(Integer.valueOf(24).equals(call(client,"preview_particles",Map.of("id",emitter,"action","emit")).get("visible")),"Emit burst");
        check(Integer.valueOf(0).equals(call(client,"preview_particles",Map.of("id",emitter,"action","clear")).get("visible")),"Clear burst");
        check(!scene.isModified(),"Particle previews preserve clean document");
        if (app.getAudioRenderer()!=null) {
            for (var pair : List.of(List.of("play","Playing"),List.of("pause","Paused"),List.of("stop","Stopped"))) {
                check(pair.get(1).equals(call(client,"preview_audio",Map.of("id",audio,"action",pair.get(0))).get("status")),
                        "Native audio " + pair.get(0));
            }
            check(!scene.isModified(),"Audio previews preserve clean document");
            var request = edt(app::getCurrentSceneRequest);
            var source = app.enqueue(() -> (com.jme3.audio.AudioNode)((Node)request.getRootNode()).getChild("Ambient")).get(5,TimeUnit.SECONDS);
            call(client,"preview_audio",Map.of("id",audio,"action","play"));
            call(client,"delete_object",Map.of("id",audio));
            await(() -> app.enqueue(() -> source.getStatus()==com.jme3.audio.AudioSource.Status.Stopped).get(5,TimeUnit.SECONDS),
                    "Removing a looping source stops its preview");
            edt(() -> { undo.undo(); return null; });
            call(client,"save_scene",Map.of());
            call(client,"preview_audio",Map.of("id",audio,"action","play"));
            // Exercise the same context teardown/recreation as ALC_EXT_disconnect without touching the user's device.
            app.enqueue(()->{
                var renderer=(com.jme3.audio.openal.ALAudioRenderer)app.getAudioRenderer();
                var lock=renderer.getClass().getDeclaredField("threadLock"); lock.setAccessible(true);
                var reset=renderer.getClass().getDeclaredMethod("restartAudioRenderer"); reset.setAccessible(true);
                synchronized(lock.get(renderer)) { reset.invoke(renderer); }
                return true;
            }).get(10,TimeUnit.SECONDS);
            check("Stopped".equals(media(client,audio,"audio").get("status")),"Released source after audio context loss");
            call(client,"preview_audio",Map.of("id",audio,"action","play"));
            call(client,"close_scene",Map.of());
            await(()->source.getStatus()==com.jme3.audio.AudioSource.Status.Stopped,"Closing the document releases the source");
            scene.closeAsset(); manager.clearCache();
            if (app.getContext() instanceof com.jme3.system.JmeCanvasContext) edt(()->{
                var viewer=com.jme3.gde.core.sceneviewer.SceneViewerTopComponent.findInstance();
                viewer.open(); viewer.requestActive(); return null;
            });
            openScene(app,scene);
            report.println("PASS Native audio playback, source removal, audio context reset, restart and document close");
        } else {
            check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("preview_audio",Map.of("id",audio,"action","play"))).isError()),
                    "Unavailable SDK audio output reported");
            report.println("SKIP Native playback (SDK audio renderer unavailable)");
        }
        check(!scene.isModified(),"Media previews preserve clean document");
        scene.closeAsset();
        manager.clearCache();
        openScene(app,scene);
        var children = (List<?>)call(client,"get_scene_tree",Map.of()).get("children");
        var savedAudio = media(client,((Map<?,?>)children.get(children.size()-2)).get("id"),"audio");
        var savedEmitter = media(client,((Map<?,?>)children.getLast()).get("id"),"emitter");
        check("preview.wav".equals(savedAudio.get("asset")) && Boolean.TRUE.equals(savedAudio.get("looping"))
                && Double.valueOf(1.5).equals(savedAudio.get("pitch")),"Reopened audio source");
        check(Integer.valueOf(24).equals(savedEmitter.get("capacity")) && Double.valueOf(0).equals(savedEmitter.get("rate"))
                && List.of(1.0,.5,0.0,1.0).equals(savedEmitter.get("startColor")),"Reopened emitter");
        check(Double.valueOf(.25).equals(savedAudio.get("timeOffset")) && Double.valueOf(60).equals(savedAudio.get("innerAngle"))
                && Double.valueOf(.25).equals(((Map<?,?>)savedAudio.get("dryFilter")).get("highFreqVolume"))
                && Double.valueOf(.75).equals(((Map<?,?>)savedAudio.get("reverbFilter")).get("volume")),"Audio filters, cones and offset persisted");
        if (!manager.getClassLoaders().contains(Probe.class.getClassLoader())) manager.addClassLoader(Probe.class.getClassLoader());
        var custom=call(client,"add_particle_emitter",Map.of("name","Custom influencer")).get("id");
        call(client,"update_particle_emitter",Map.of("id",custom,"rate",0,"influencer",Map.of("type","project",
                "className",FixtureInfluencer.class.getName(),"properties",Map.of("spread",.75))));
        var currentRequest=edt(app::getCurrentSceneRequest);
        app.enqueue(()->{
            var empty=new com.jme3.audio.AudioNode(); empty.setName("Native empty source");
            ((Node)currentRequest.getRootNode()).attachChild(empty);
            return true;
        }).get(5,TimeUnit.SECONDS);
        edt(()->{currentRequest.getJmeNode().refresh(true); return null;});
        var empty=childId(call(client,"get_scene_tree",Map.of()),"Native empty source");
        call(client,"replace_audio_clip",Map.of("id",empty,"asset","stereo.ogg"));
        call(client,"undo_scene",Map.of());
        check(media(client,empty,"audio").get("asset")==null,"Undo assignment returns a native source to its empty state");
        call(client,"redo_scene",Map.of());
        var branch=call(client,"create_node",Map.of("name","Emitters")).get("id");
        var first=call(client,"add_particle_emitter",Map.of("name","Radial","parent",branch)).get("id");
        var second=call(client,"add_particle_emitter",Map.of("name","Newtonian","parent",branch)).get("id");
        call(client,"update_particle_emitter",Map.of("id",first,"rate",0,"capacity",8,"imagesX",2,"imagesY",3,
                "worldSpace",false,"randomAngle",true,"shape",Map.of("type","box","min",List.of(-1,-1,-1),"max",List.of(1,1,1)),
                "influencer",Map.of("type","radial","origin",List.of(1,0,0),"radialVelocity",2)));
        var surface=call(client,"create_primitive",Map.of("name","Emission surface","shape","box")).get("id");
        call(client,"update_particle_emitter",Map.of("id",second,"capacity",9,"rate",0,"rotateSpeed",1,"facingVelocity",true,
                "shape",Map.of("type","meshFace","geometryId",surface),"influencer",Map.of("type","newtonian","normalVelocity",2)));
        try (var stream=manager.getAssetFolder().createData("Sparks.j3m").getOutputStream()) {
            stream.write("Material Sparks : Common/MatDefs/Misc/Particle.j3md {\n MaterialParameters {\n }\n}\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        call(client,"assign_material",Map.of("id",first,"asset","Sparks.j3m"));
        call(client,"transform_object",Map.of("id",branch,"translation",List.of(350,0,0)));
        call(client,"set_viewport_camera",Map.of("position",List.of(350,0,5),"lookAt",List.of(350,0,0),"projection","perspective","fov",55));
        call(client,"update_particle_emitter",Map.of("id",first,"startColor",List.of(1,0,1,1),"endColor",List.of(1,0,1,1),
                "startSize",.4,"endSize",.4));
        int beforeBurst=magentaPixels(client);
        for(var em:List.of(first,second)) check(call(client,"get_property_sheet",Map.of("id",em)).get("nodeType").toString().contains("Particle"),"Native particle sheet");
        call(client,"save_scene",Map.of());
        var burst=call(client,"preview_particles",Map.of("id",branch,"action","emit"));
        check(Integer.valueOf(17).equals(burst.get("visible")) && Integer.valueOf(2).equals(burst.get("emitters")),"Recursive burst across two emitters");
        check(magentaPixels(client)>beforeBurst+10,"Particle burst adds visible magenta pixels to the viewport");
        call(client,"preview_particles",Map.of("id",branch,"action","clear"));
        check(!scene.isModified(),"Branch preview preserves saved state");
        scene.closeAsset(); manager.clearCache(); openScene(app,scene);
        var reopened=call(client,"get_scene_tree",Map.of());
        var savedStereo=media(client,childId(reopened,"Native empty source"),"audio");
        check("stereo.ogg".equals(savedStereo.get("asset")) && Integer.valueOf(2).equals(savedStereo.get("channels")),"Stereo clip assignment persisted");
        var projectInfluencer=(Map<?,?>)media(client,childId(reopened,"Custom influencer"),"emitter").get("influencer");
        check(Double.valueOf(.75).equals(((Map<?,?>)((Map<?,?>)projectInfluencer.get("properties")).get("spread")).get("value")),"Project influencer persisted");
        check("Sparks.j3m".equals(call(client,"get_object_properties",Map.of("id",childId(reopened,"Radial"))).get("materialAsset")),"Particle material assignment persisted");
        check(Integer.valueOf(9).equals(call(client,"preview_particles",Map.of("id",childId(reopened,"Newtonian"),"action","emit")).get("visible")),
                "Reopened mesh emits with the stored vertices and normals");
        var radial=media(client,childId(reopened,"Radial"),"emitter");
        var newton=media(client,childId(reopened,"Newtonian"),"emitter");
        check(Integer.valueOf(3).equals(radial.get("imagesY")) && "radial".equals(((Map<?,?>)radial.get("influencer")).get("type")) &&
                "meshFace".equals(((Map<?,?>)newton.get("shape")).get("type")),"Particle shape, atlas and influencer persist");
        report.println("PASS Audio WAV/OGG, mono/stereo, filters, source replacement and particle shapes, influencers and recursive preview");
    }

    private static int magentaPixels(McpSyncClient client) throws Exception {
        var reply=Probe.invoke(client,new CallToolRequest("take_screenshot",Map.of()));
        var png=(io.modelcontextprotocol.spec.McpSchema.ImageContent)reply.content().getFirst();
        var image=javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(java.util.Base64.getDecoder().decode(png.data())));
        int count=0;
        for(int y=0;y<image.getHeight();y++) for(int x=0;x<image.getWidth();x++) {
            int rgb=image.getRGB(x,y);
            if(((rgb>>16)&255)>140 && ((rgb>>8)&255)<70 && (rgb&255)>140) count++;
        }
        return count;
    }

    private static Object childId(Map<?,?> tree,String name) {
        if(name.equals(tree.get("name"))) return tree.get("id");
        if(tree.get("children") instanceof List<?> list) for(var item:list) {
            var found=childId((Map<?,?>)item,name);
            if(found!=null) return found;
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static void testAnimation(McpSyncClient client,SceneApplication app,BinaryModelDataObject scene,
            ProjectAssetManager manager,PrintWriter report) throws Exception {
        var modern=new Node("Rig");
        var hip=new com.jme3.anim.Joint("Hip");
        var hand=new com.jme3.anim.Joint("Hand");
        hip.addChild(hand);
        var arm=new com.jme3.anim.Armature(new com.jme3.anim.Joint[]{hip,hand});
        arm.saveBindPose(); arm.saveInitialPose();
        var composer=new com.jme3.anim.AnimComposer();
        for(var joint:List.of(hip,hand)) {
            var clip=new com.jme3.anim.AnimClip(joint.getName()+"Move");
            clip.setTracks(new com.jme3.anim.AnimTrack[]{new com.jme3.anim.TransformTrack(joint,new float[]{0,1},
                    new com.jme3.math.Vector3f[]{new com.jme3.math.Vector3f(),new com.jme3.math.Vector3f(2,0,0)},null,null)});
            composer.addAnimClip(clip);
        }
        modern.addControl(composer); modern.addControl(new com.jme3.anim.SkinningControl(arm));
        var legacy=new Node("LegacyRig");
        var bone=new com.jme3.animation.Bone("Base");
        var old=new com.jme3.animation.AnimControl(new com.jme3.animation.Skeleton(new com.jme3.animation.Bone[]{bone}));
        var source=new com.jme3.animation.Animation("Source",2);
        source.setTracks(new com.jme3.animation.Track[]{new com.jme3.animation.BoneTrack(0,new float[]{0,1,2},
                new com.jme3.math.Vector3f[]{new com.jme3.math.Vector3f(),new com.jme3.math.Vector3f(0,1,0),new com.jme3.math.Vector3f(0,2,0)},
                new com.jme3.math.Quaternion[]{new com.jme3.math.Quaternion(),new com.jme3.math.Quaternion(),new com.jme3.math.Quaternion()})});
        old.addAnim(source); legacy.addControl(old);
        var fixtures=new Node("Animation fixtures"); fixtures.attachChild(modern); fixtures.attachChild(legacy);
        try(var stream=manager.getAssetFolder().createData("Rigs.j3o").getOutputStream()) { BinaryExporter.getInstance().save(fixtures,stream); }
        call(client,"add_model",Map.of("asset","Rigs.j3o"));
        var tree=call(client,"get_scene_tree",Map.of());
        Object rig=childId(tree,"Rig"), oldRig=childId(tree,"LegacyRig");
        call(client,"edit_animation",Map.of("id",rig,"action","layer","layer","Upper","joints",List.of("Hand")));
        check(ConstructionProbe.rejected(client,"edit_animation",Map.of("id",rig,"action","layer","layer","Upper","joints",List.of("Absent"))),"Reject missing joint without changing the existing mask");
        call(client,"edit_animation",Map.of("id",rig,"action","layer","layer","Extra"));
        call(client,"edit_animation",Map.of("id",rig,"action","removeLayer","layer","Upper"));
        call(client,"undo_scene",Map.of());
        call(client,"edit_animation",Map.of("id",rig,"action","renameClip","system","modern","clip","HipMove","name","Walk"));
        call(client,"edit_animation",Map.of("id",rig,"action","removeClip","system","modern","clip","Walk"));
        call(client,"undo_scene",Map.of());
        call(client,"edit_animation",Map.of("id",rig,"action","attachJoint","joint","Hand"));
        call(client,"undo_scene",Map.of());
        check(childId(call(client,"get_scene_tree",Map.of()),"Hand_attachnode")==null,"Undo attachment");
        call(client,"redo_scene",Map.of());
        check(childId(call(client,"get_scene_tree",Map.of()),"Hand_attachnode")!=null,"Redo attachment");
        call(client,"preview_animation",Map.of("id",rig,"system","modern","action","play","clip","Walk"));
        call(client,"preview_animation",Map.of("id",rig,"system","modern","action","play","layer","Upper","clip","HandMove"));
        call(client,"preview_animation",Map.of("id",rig,"system","modern","action","seek","layer","Upper","time",.5));
        var req=edt(app::getCurrentSceneRequest);
        await(()->app.enqueue(()->((Node)req.getRootNode()).getChild("Rig").getControl(com.jme3.anim.SkinningControl.class)
                .getArmature().getJoint("Hand").getLocalTranslation().x>.1f).get(5,TimeUnit.SECONDS),"Masked layer animates the hand");
        for(var layer:List.of("Upper",com.jme3.anim.AnimComposer.DEFAULT_LAYER))
            call(client,"preview_animation",Map.of("id",rig,"system","modern","action","stop","layer",layer));
        check(app.enqueue(()->((Node)req.getRootNode()).getChild("Rig").getControl(com.jme3.anim.SkinningControl.class)
                .getArmature().getJoint("Hand").getLocalTranslation().length()<.001f).get(5,TimeUnit.SECONDS),"Stop restores authored joint pose");
        var sound=call(client,"add_audio_node",Map.of("name","Track sound","asset","preview.wav","parent",oldRig)).get("id");
        var sparks=call(client,"add_particle_emitter",Map.of("name","Track sparks","parent",oldRig)).get("id");
        call(client,"edit_animation",Map.of("id",oldRig,"action","extract","clip","Source","name","Excerpt","startFrame",1,"endFrame",2));
        call(client,"edit_animation",Map.of("id",oldRig,"action","addAudioTrack","clip","Excerpt","target",sound,"offset",.25));
        call(client,"edit_animation",Map.of("id",oldRig,"action","addEffectTrack","clip","Excerpt","target",sparks,"offset",.5));
        call(client,"undo_scene",Map.of()); call(client,"redo_scene",Map.of());
        call(client,"edit_animation",Map.of("id",oldRig,"action","removeTrack","clip","Excerpt","track",1));
        call(client,"undo_scene",Map.of());
        call(client,"edit_animation",Map.of("id",oldRig,"action","removeClip","system","legacy","clip","Excerpt"));
        call(client,"undo_scene",Map.of());
        var newSound=call(client,"add_audio_node",Map.of("name","Track replacement","asset","preview.wav","parent",oldRig)).get("id");
        call(client,"edit_animation",Map.of("id",oldRig,"action","updateTrack","clip","Excerpt","track",1,"offset",.125,"target",newSound));
        call(client,"undo_scene",Map.of());
        call(client,"redo_scene",Map.of());
        sound=newSound;
        check(Boolean.TRUE.equals(call(client,"animation_track_visibility",Map.of("id",oldRig,"effect",true,"audio",true,"bone",true)).get("audio")),"Native track filters");
        call(client,"preview_animation",Map.of("id",oldRig,"system","legacy","action","play","clip","Excerpt","channel",0,"loopMode","Loop"));
        call(client,"preview_animation",Map.of("id",oldRig,"system","legacy","action","seek","time",.65));
        await(()->((Number)media(client,sparks,"emitter").get("visible")).intValue()>0,"Legacy effect track emitted particles");
        check("Playing".equals(media(client,sound,"audio").get("status")),"Legacy audio track reached its offset");
        call(client,"preview_animation",Map.of("id",oldRig,"system","legacy","action","stop"));
        check("Stopped".equals(media(client,sound,"audio").get("status")) &&
                Integer.valueOf(0).equals(media(client,sparks,"emitter").get("visible")) && Double.valueOf(0).equals(media(client,sparks,"emitter").get("rate")),
                "Stopping the legacy channel releases its sound and restores the emitter");
        call(client,"save_scene",Map.of());
        scene.closeAsset(); manager.clearCache(); openScene(app,scene);
        tree=call(client,"get_scene_tree",Map.of());
        rig=childId(tree,"Rig"); oldRig=childId(tree,"LegacyRig");
        var layers=(Map<?,?>)media(client,rig,"animComposer").get("layers");
        check(List.copyOf(layers.keySet()).equals(List.of(com.jme3.anim.AnimComposer.DEFAULT_LAYER,"Upper","Extra")) &&
                List.of("Hand").equals(((Map<?,?>)layers.get("Upper")).get("joints"))
                && ((Map<?,?>)layers.get("Upper")).get("clip")==null && childId(tree,"Hand_attachnode")!=null,"Layers, mask and attachment persisted; playback ended");
        var clips=(Map<?,?>)media(client,oldRig,"legacyAnimation").get("clips");
        var excerpt=(Map<?,?>)clips.get("Excerpt");
        var tracks=(List<?>)excerpt.get("tracks");
        check(Double.valueOf(1).equals(excerpt.get("length")) && tracks.size()==3 &&
                "Track replacement".equals(((Map<?,?>)tracks.get(1)).get("target")) && Double.valueOf(.125).equals(((Map<?,?>)tracks.get(1)).get("offset"))
                && Double.valueOf(.5).equals(((Map<?,?>)tracks.get(2)).get("offset")),"Legacy frames, audio/effect tracks and offsets persisted");
        check(Boolean.FALSE.equals(call(client,"animation_track_visibility",Map.of("id",oldRig,"bone",false)).get("bone")),"Reopened native legacy editor");
        report.println("PASS Modern layers, pose, joint mask and anchor; legacy channels, extraction, track visibility, audio/effects and reopen");
    }

    private static Map<?,?> media(McpSyncClient client,Object id,String key) throws Exception {
        return (Map<?,?>)call(client,"get_object_properties",Map.of("id",id)).get(key);
    }

    private static void testAcceptance(McpSyncClient client, SceneApplication app, BinaryModelDataObject scene,
            ProjectAssetManager manager, Path profile, PrintWriter report) throws Exception {
        Object stand = call(client,"create_node",Map.of("name","Signal station")).get("id");
        call(client,"transform_object",Map.of("id",stand,"translation",List.of(200,4,0)));
        Object signal = call(client,"create_primitive",Map.of("name","Signal","shape","box")).get("id");
        call(client,"reparent_object",Map.of("id",signal,"parent",stand));
        call(client,"assign_material",Map.of("id",signal,"asset","Finish.j3m"));
        Object speaker = call(client,"add_audio_node",Map.of("parent",stand,"name","Beacon","asset","preview.wav")).get("id");
        call(client,"transform_object",Map.of("id",speaker,"translation",List.of(2,0,0)));
        call(client,"add_scene_control",Map.of("id",signal,"type","rigidBody","mass",0));
        call(client,"save_scene",Map.of());
        scene.closeAsset();
        manager.clearCache();
        openScene(app,scene);
        var children = (List<?>)call(client,"get_scene_tree",Map.of()).get("children");
        var station = (Map<?,?>)children.getLast();
        check("Signal station".equals(station.get("name")),"Reopened station");
        var parts = (List<?>)station.get("children");
        signal = ((Map<?,?>)parts.getFirst()).get("id");
        check("preview.wav".equals(media(client,((Map<?,?>)parts.getLast()).get("id"),"audio").get("asset"))
                && controls(client,signal).size()==1,"Reopened station sound and body");
        call(client,"set_viewport_options",Map.of("grid",false,"selectionOutline",false));
        call(client,"set_viewport_camera",Map.of("position",List.of(200,4,4),"lookAt",List.of(200,4,0),
                "projection","perspective","fov",55));
        var history = Lookup.getDefault().lookup(SceneUndoRedoManager.class);
        call(client,"transform_object",Map.of("id",signal,"translation",List.of(10,0,0)));
        check(!greenSignal(client,profile,"signal-away.png"),"Signal leaves the camera frame");
        edt(() -> { history.undo(); return null; });
        check(greenSignal(client,profile,"signal.png"),"Undo restores the green signal in the viewport PNG");
        call(client,"set_viewer_display",Map.of("wireframe",true));
        try {
            check(!greenSignal(client,profile,"signal-wireframe.png"),"Native wireframe changes rendered surface");
        } finally { call(client,"set_viewer_display",Map.of("wireframe",false)); }
        edt(() -> { history.redo(); return null; });
        check(!greenSignal(client,profile,"signal-away.png"),"Redo moves the signal out of frame again");
        edt(() -> { history.undo(); return null; });
        call(client,"save_scene",Map.of());
        report.println("PASS Signal station acceptance: hierarchy, material, body, sound, reopen and rendered PNG before/after undo/redo");
    }

    private static boolean greenSignal(McpSyncClient client, Path profile, String file) throws Exception {
        var reply = Probe.invoke(client,new CallToolRequest("take_screenshot",Map.of()));
        check(!Boolean.TRUE.equals(reply.isError()),"Viewport capture failed: " +
                (Boolean.TRUE.equals(reply.isError()) ? reply.content() : ""));
        var image = (io.modelcontextprotocol.spec.McpSchema.ImageContent)reply.content().getFirst();
        check("image/png".equals(image.mimeType()),"Viewport PNG media type");
        var bytes = java.util.Base64.getDecoder().decode(image.data());
        Files.write(profile.resolve(file),bytes);
        var frame = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
        check(frame!=null && frame.getWidth()>=32 && frame.getHeight()>=32,"Usable viewport PNG");
        int green = 0;
        int samples = 0;
        for (int y=frame.getHeight()*48/100; y<=frame.getHeight()*52/100; y++) {
            for (int x=frame.getWidth()*48/100; x<=frame.getWidth()*52/100; x++) {
                var pixel = new java.awt.Color(frame.getRGB(x,y));
                if (pixel.getGreen()>150 && pixel.getGreen()>pixel.getRed()+60 && pixel.getGreen()>pixel.getBlue()+60) green++;
                samples++;
            }
        }
        return green > samples/2;
    }

    private static void testMaterialDocuments(McpSyncClient c,Path root,ProjectAssetManager manager,PrintWriter log) throws Exception {
        var ide=org.netbeans.api.project.ui.OpenProjects.getDefault();
        ide.open(new org.netbeans.api.project.Project[]{manager.getProject()},false);
        ide.openProjects().get(15,TimeUnit.SECONDS);
        String project=manager.getAssetFolder().getPath(),first="Workshop.j3m",copy="WorkshopCopy.j3m";
        String unshaded="Common/MatDefs/Misc/Unshaded.j3md",lighting="Common/MatDefs/Light/Lighting.j3md";
        check(call(c,"list_material_documents",Map.of()).get("projects").toString().contains(project),"Discover material project");
        for(String invalid:List.of("../Escape.j3m","a\\b.j3m","file.txt"))
            check(ConstructionProbe.rejected(c,"create_material",Map.of("project",project,"asset",invalid,"definition",unshaded)),"Reject "+invalid);
        check(ConstructionProbe.rejected(c,"create_material",Map.of("project",project,"asset",first,"definition","Missing.j3md"))
                && !Files.exists(root.resolve(first)),"Invalid definition leaves no file");
        call(c,"create_material",Map.of("project",project,"asset",first,"definition",unshaded,"name","Metal original"));
        var editor=edt(()->TopComponent.getRegistry().getActivated());
        edt(()->{var toggle=findSaveToggle(editor);if(toggle.isSelected())toggle.doClick();return null;});
        String original=Files.readString(root.resolve(first));
        call(c,"rename_material",Map.of("name","Taller"));
        call(c,"set_material_scalar",Map.of("parameter","PointSize","value",4));
        call(c,"set_material_scalar",Map.of("parameter","FilterMode","value",2));
        check(ConstructionProbe.rejected(c,"change_material_definition",Map.of("definition",lighting)),"Reject incompatible override");
        check(ConstructionProbe.rejected(c,"close_material",Map.of()),"Protect draft");
        call(c,"save_material_as",Map.of("asset",copy));
        check(Files.readString(root.resolve(first)).equals(original) && Files.readString(root.resolve(copy)).contains("Taller"),"Copy draft without saving original");
        check(((List<?>)call(c,"list_material_documents",Map.of()).get("opened")).size()>=2,"Two material tabs");
        check(ConstructionProbe.rejected(c,"save_material_as",Map.of("asset",first)),"Prevent overwrite");
        call(c,"open_material",Map.of("project",project,"asset",first));
        check(edt(()->TopComponent.getRegistry().getActivated()==editor),"Reuse original material tab");
        var changed=call(c,"change_material_definition",Map.of("definition",lighting,"onIncompatible","drop"));
        check(((List<?>)changed.get("removed")).equals(List.of("PointSize")),"Report discarded parameters");
        var info=call(c,"get_active_material",Map.of());
        check(lighting.equals(info.get("definition")) && "Taller".equals(info.get("name")),"New definition and name");
        var params=(Map<?,?>)info.get("parameters");
        check(Boolean.TRUE.equals(((Map<?,?>)params.get("FilterMode")).get("explicit")),"Compatible override preserved");
        edt(()->{editor.getUndoRedo().undo();return null;});
        check(unshaded.equals(call(c,"get_active_material",Map.of()).get("definition")),"Undo whole migration");
        edt(()->{editor.getUndoRedo().redo();return null;});
        call(c,"set_material_scalar",Map.of("parameter","Shininess","value",1));
        var same=(Map<?,?>)((Map<?,?>)call(c,"get_active_material",Map.of()).get("parameters")).get("Shininess");
        check(Boolean.TRUE.equals(same.get("explicit")) && same.get("value").equals(same.get("default")),"Explicit assignment equal to default");
        call(c,"set_material_scalar",Map.of("parameter","Shininess","value",27));
        call(c,"reset_material_parameter",Map.of("parameter","Shininess"));
        var entry=(Map<?,?>)((Map<?,?>)call(c,"get_active_material",Map.of()).get("parameters")).get("Shininess");
        check(Boolean.FALSE.equals(entry.get("explicit")) && entry.get("value").equals(entry.get("default")),"Restored default");
        call(c,"save_material",Map.of());
        call(c,"rename_material",Map.of("name","Discard me"));
        call(c,"close_material",Map.of("onModified","discard"));
        call(c,"open_material",Map.of("project",project,"asset",first));
        info=call(c,"get_active_material",Map.of());
        check("Taller".equals(info.get("name")) && lighting.equals(info.get("definition")),"Reopened saved material after discard");
        call(c,"close_material",Map.of());
        call(c,"open_material",Map.of("project",project,"asset",copy));
        check(unshaded.equals(call(c,"get_active_material",Map.of()).get("definition")),"Independent copy on disk");
        var copyEditor=edt(()->TopComponent.getRegistry().getActivated());
        edt(()->{var toggle=findSaveToggle(copyEditor);if(toggle.isSelected())toggle.doClick();return null;});
        call(c,"rename_material",Map.of("name","Finish saved"));
        call(c,"close_material",Map.of("onModified","save"));
        check(Files.readString(root.resolve(copy)).contains("Finish saved"),"Save on close");
        log.println("PASS material projects, two native tabs, draft copy, close policies, definition migration, default, undo/redo and reopen");
    }

    private static Map<?,?> materialParam(McpSyncClient client,String name) throws Exception {
        return (Map<?,?>)((Map<?,?>)call(client,"get_active_material",Map.of()).get("parameters")).get(name);
    }

    private static JCheckBox textureFlip(Container parent,String parameter){
        boolean row=false;
        JCheckBox flip=null;
        for(Component child:parent.getComponents()){
            if(child instanceof javax.swing.JLabel label && parameter.equals(label.getText())) row=true;
            if(child instanceof JCheckBox box && "flip".equalsIgnoreCase(box.getText())) flip=box;
        }
        if(row && flip!=null)return flip;
        for(Component child:parent.getComponents())if(child instanceof Container nested){
            var found=textureFlip(nested,parameter);
            if(found!=null)return found;
        }
        return null;
    }

    private static void writeTestDds(Path file,boolean volume) throws Exception {
        int slices=volume?2:6;
        var bytes=java.nio.ByteBuffer.allocate(128+4*4*4*slices).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        bytes.putInt(0x20534444).putInt(124).putInt(0x100f | (volume?0x800000:0));
        bytes.putInt(4).putInt(4).putInt(16).putInt(volume?slices:0).putInt(0);
        bytes.position(76);
        bytes.putInt(32).putInt(0x41).putInt(0).putInt(32);
        bytes.putInt(0xff0000).putInt(0xff00).putInt(0xff).putInt(0xff000000);
        bytes.putInt(0x1008).putInt(volume?0x200000:0xfe00);
        bytes.position(128);
        while(bytes.hasRemaining())bytes.putInt(0xff53806e);
        Files.write(file,bytes.array());
    }

    private static void testMaterialMaps(McpSyncClient c,Path root,ProjectAssetManager manager,PrintWriter log) throws Exception {
        var ide=org.netbeans.api.project.ui.OpenProjects.getDefault();
        ide.open(new org.netbeans.api.project.Project[]{manager.getProject()},false);
        ide.openProjects().get(15,TimeUnit.SECONDS);
        String project=manager.getAssetFolder().getPath(), pbr="Common/MatDefs/Light/PBRLighting.j3md";
        String base="Textures/Flip Repeat enamel.png",normal="Textures/Normal.png",orm="Textures/ORM.png";
        Path images=Files.createDirectories(root.resolve("Textures"));
        for(String asset:List.of(base,normal,orm)){
            var img=new java.awt.image.BufferedImage(32,32,java.awt.image.BufferedImage.TYPE_INT_RGB);
            for(int y=0;y<32;y++)for(int x=0;x<32;x++){
                int level=(x/4+y/4)%2;
                img.setRGB(x,y,asset.equals(base)?(level==0?0x285e64:0xcd8540):
                        asset.equals(normal)?(level==0?0x8080ff:0x8980fe):(level==0?0xff6090:0xff9080));
            }
            javax.imageio.ImageIO.write(img,"png",root.resolve(asset).toFile());
        }
        Files.createDirectories(root.resolve("Materials"));
        FileUtil.refreshFor(images.toFile(),root.toFile());
        String doc="Materials/Enamel.j3m";
        call(c,"create_material",Map.of("project",project,"asset",doc,"definition",pbr));
        var editor=edt(()->TopComponent.getRegistry().getActivated());
        edt(()->{var toggle=findSaveToggle(editor);if(toggle.isSelected())toggle.doClick();return null;});
        check(((List<?>)call(c,"list_material_textures",Map.of()).get("textures")).containsAll(List.of(base,normal,orm)),"Project texture discovery");
        call(c,"set_material_texture",Map.of("parameter","BaseColorMap","asset",base,"flipY",true,"repeat",true));
        call(c,"set_material_texture",Map.of("parameter","NormalMap","asset",normal,"wrap",Map.of("S","Repeat","T","EdgeClamp"),
                "minFilter","Trilinear","magFilter","Nearest"));
        call(c,"set_material_texture",Map.of("parameter","MetallicRoughnessMap","asset",orm));
        call(c,"set_material_scalar",Map.of("parameter","AoPackedInMRMap","value",true));
        call(c,"set_material_vector",Map.of("parameter","HSVOffset","value",List.of(-.1,.2,.125)));
        var buffer=editor.getLookup().lookup(Document.class);
        String before=edt(()->buffer.getText(0,buffer.getLength()));
        check(!Files.readString(root.resolve(doc)).equals(before),"PBR changes remain in the draft");
        for(var bad:List.of(Map.of("parameter","NormalMap","asset","Textures/Missing.png"),
                Map.of("parameter","NormalMap","asset","../Normal.png"),Map.of("parameter","Roughness","asset",orm),
                Map.of("parameter","NormalMap","asset",normal,"wrap",Map.of("R","Repeat")),
                Map.of("parameter","NormalMap","asset",normal,"magFilter","Invalid"))){
            check(ConstructionProbe.rejected(c,"set_material_texture",new java.util.HashMap<>(bad)),"Reject map "+bad);
        }
        check(ConstructionProbe.rejected(c,"set_material_vector",Map.of("parameter","HSVOffset","value",List.of(1,2))),"Reject vector arity");
        check(ConstructionProbe.rejected(c,"set_material_vector",Map.of("parameter","BaseColor","value",List.of(-1,2,3,4))),"Preserve Color type contract");
        check(before.equals(edt(()->buffer.getText(0,buffer.getLength()))),"Invalid properties leave draft intact");
        call(c,"reset_material_parameter",Map.of("parameter","NormalMap"));
        check(!Boolean.TRUE.equals(materialParam(c,"NormalMap").get("explicit")),"Cleared texture");
        edt(()->{editor.getUndoRedo().undo();return null;});
        check(before.equals(edt(()->buffer.getText(0,buffer.getLength()))),"Undo restores sampler and reference");
        edt(()->{editor.getUndoRedo().redo();editor.getUndoRedo().undo();return null;});
        call(c,"save_material",Map.of());call(c,"close_material",Map.of());
        call(c,"open_material",Map.of("project",project,"asset",doc));
        var tex=(Map<?,?>)materialParam(c,"BaseColorMap").get("texture");
        check(base.equals(tex.get("asset")) && Boolean.TRUE.equals(tex.get("flipY")) && ((Map<?,?>)tex.get("wrap")).get("S").equals("Repeat"),"Base color sampler after reopen");
        tex=(Map<?,?>)materialParam(c,"NormalMap").get("texture");
        check(normal.equals(tex.get("asset")) && tex.get("wrap").equals(Map.of("S","Repeat","T","EdgeClamp")) &&
                "Trilinear".equals(tex.get("minFilter")) && "Nearest".equals(tex.get("magFilter")),"Normal sampler after reopen: "+tex);
        check(orm.equals(((Map<?,?>)materialParam(c,"MetallicRoughnessMap").get("texture")).get("asset")),"Packed map after reopen");
        var reopened=edt(()->TopComponent.getRegistry().getActivated());
        await(()->edt(()->textureFlip(reopened,"NormalMap")!=null),"Native texture row");
        edt(()->{textureFlip(reopened,"NormalMap").doClick();return null;});
        var fromWidget=(Map<?,?>)materialParam(c,"NormalMap").get("texture");
        check(Boolean.TRUE.equals(fromWidget.get("flipY")) && tex.get("wrap").equals(fromWidget.get("wrap"))
                && "Nearest".equals(fromWidget.get("magFilter")) && normal.equals(fromWidget.get("asset")),"Native flip preserves sampler and key");
        edt(()->{textureFlip(reopened,"NormalMap").doClick();return null;});
        call(c,"save_material",Map.of());
        check("-0.1 0.2 0.125".equals(materialParam(c,"HSVOffset").get("value")),"PBR vector after reopen");
        call(c,"close_material",Map.of());
        writeTestDds(images.resolve("Cube.dds"),false);
        writeTestDds(images.resolve("Volume.dds"),true);
        FileUtil.refreshFor(images.toFile());
        String custom="Materials/Vectors.j3md";
        try(var stream=manager.locateAsset(new com.jme3.asset.AssetKey<>(pbr)).openStream()){
            String definition=new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            Files.writeString(root.resolve(custom),definition.replace("MaterialParameters {","MaterialParameters {\n Vector2 Offset\n Vector4 Coefficients\n Matrix4 Transform\n TextureCubeMap Cube\n Texture3D Volume\n TextureArray Layers\n"));
        }
        FileUtil.refreshFor(root.resolve(custom).toFile());
        call(c,"create_material",Map.of("project",project,"asset","Materials/Vectors.j3m","definition",custom));
        check(ConstructionProbe.rejected(c,"set_material_texture",Map.of("parameter","Cube","asset",base)),"Flat image is not a cube");
        check(ConstructionProbe.rejected(c,"set_material_texture",Map.of("parameter","Volume","asset",base)),"Flat image is not a volume");
        check(ConstructionProbe.rejected(c,"set_material_texture",Map.of("parameter","Layers","asset",base)),"Flat image is not a texture array");
        call(c,"set_material_texture",Map.of("parameter","Cube","asset","Textures/Cube.dds","wrap",Map.of("R","EdgeClamp")));
        call(c,"set_material_texture",Map.of("parameter","Volume","asset","Textures/Volume.dds","minFilter","BilinearNoMipMaps"));
        call(c,"set_material_vector",Map.of("parameter","Offset","value",List.of(-1,2)));
        call(c,"set_material_vector",Map.of("parameter","Coefficients","value",List.of(3,0,-1,.5)));
        check(ConstructionProbe.rejected(c,"set_material_vector",Map.of("parameter","Transform","value",List.of(1,2,3,4))),"Unsupported J3M matrix literal");
        call(c,"save_material",Map.of());call(c,"close_material",Map.of());
        call(c,"open_material",Map.of("project",project,"asset","Materials/Vectors.j3m"));
        check("-1.0 2.0".equals(materialParam(c,"Offset").get("value")) && "3.0 0.0 -1.0 0.5".equals(materialParam(c,"Coefficients").get("value")),"Vector2 and Vector4 persisted");
        check("CubeMap".equals(((Map<?,?>)materialParam(c,"Cube").get("texture")).get("type")),"Native cube after reopen");
        check("ThreeDimensional".equals(((Map<?,?>)materialParam(c,"Volume").get("texture")).get("type")),"Native volume after reopen");
        call(c,"close_material",Map.of());
        // Move only the disposable fixture, then inspect the native missing-resource fallback.
        var missing=root.resolve(normal);
        var parked=Files.move(missing,images.resolve("Normal.moved"));
        try {
            FileUtil.refreshFor(images.toFile());
            manager.clearCache();
            call(c,"open_material",Map.of("project",project,"asset",doc));
            var unresolved=(Map<?,?>)materialParam(c,"NormalMap").get("texture");
            check(normal.equals(unresolved.get("asset")) && Boolean.FALSE.equals(unresolved.get("projectFilePresent")),"Unresolved reference remains inspectable");
            call(c,"close_material",Map.of());
        } finally {Files.move(parked,missing);FileUtil.refreshFor(images.toFile());}
        manager.clearCache();
        call(c,"open_material",Map.of("project",project,"asset",doc));
        check(Boolean.TRUE.equals(((Map<?,?>)materialParam(c,"NormalMap").get("texture")).get("projectFilePresent")),"Restored asset resolves");
        call(c,"close_material",Map.of());
        log.println("PASS PBR maps, DDS cube/volume, missing-resource recovery, filters, wrap, flip, reset/undo/redo, Vector2/3/4 and reopen");
    }
    private static void testMaterialScalars(McpSyncClient client, Path root, ProjectAssetManager manager, PrintWriter report) throws Exception {
        for(boolean immediate : List.of(false,true)){
            String definition=immediate?"Common/MatDefs/Light/Lighting.j3md":"Common/MatDefs/Misc/Unshaded.j3md";
            String scalar=immediate?"Shininess":"PointSize", flag=immediate?"UseMaterialColors":"SeparateTexCoord";
            Path path=root.resolve(immediate?"BrushedMetal.j3m":"Guide.j3m");
            String source="Material Sample : "+definition+" {\n MaterialParameters {\n  "+scalar+" : 1.0 // retain this note\n }\n}\n";
            Files.writeString(path,source);
            FileUtil.refreshFor(path.toFile());
            var data=(JMEMaterialDataObject)DataObject.find(FileUtil.toFileObject(path.toFile()));
            data.getLookupContents().add(manager);
            edt(()->{new MaterialOpenSupport(data.getPrimaryEntry()).open();return null;});
            await(()->edt(()->TopComponent.getRegistry().getActivated().getLookup().lookup(JMEMaterialDataObject.class)==data),"Open "+definition);
            var editor=edt(()->TopComponent.getRegistry().getActivated());
            edt(()->{var toggle=findSaveToggle(editor);if(toggle.isSelected()!=immediate)toggle.doClick();return null;});
            call(client,"set_material_scalar",Map.of("parameter",scalar,"value",2.5));
            call(client,"set_material_scalar",Map.of("parameter",flag,"value",false));
            call(client,"set_material_scalar",Map.of("parameter","FilterMode","value",2));
            var buffer=editor.getLookup().lookup(Document.class);
            String edited=edt(()->buffer.getText(0,buffer.getLength()));
            check(edited.contains("2.5 // retain this note") && edited.contains(flag+" : false") && edited.contains("FilterMode : 2"),"Typed literals in native buffer");
            check(Files.readString(path).equals(immediate?edited:source),"Scalar save mode");
            for(var bad:List.of(Map.of("parameter","FilterMode","value",.5),Map.of("parameter","FilterMode","value",2147483648L),
                    Map.of("parameter",flag,"value","false"),Map.of("parameter","Unknown","value",1),Map.of("parameter",scalar,"value",false))){
                check(Boolean.TRUE.equals(invoke(client,new CallToolRequest("set_material_scalar",new java.util.HashMap<>(bad))).isError()),"Reject "+bad);
            }
            check(edited.equals(edt(()->buffer.getText(0,buffer.getLength()))),"Rejected writes preserve source");
            edt(()->{editor.getUndoRedo().undo();return null;});
            check(!edt(()->buffer.getText(0,buffer.getLength())).contains("FilterMode : 2"),"Native undo after rejected writes");
            edt(()->{editor.getUndoRedo().redo();var save=data.getLookup().lookup(org.openide.cookies.SaveCookie.class);if(save!=null)save.save();return null;});
            check(Files.readString(path).equals(edited),"Redo and save exact document");
            edt(()->{editor.close();new MaterialOpenSupport(data.getPrimaryEntry()).open();return null;});
            await(()->edt(()->TopComponent.getRegistry().getActivated().getLookup().lookup(JMEMaterialDataObject.class)==data),"Reopen "+definition);
            var params=(Map<?,?>)call(client,"get_active_material",Map.of()).get("parameters");
            check("2.5".equals(((Map<?,?>)params.get(scalar)).get("value")) && "2".equals(((Map<?,?>)params.get("FilterMode")).get("value"))
                    && "false".equals(((Map<?,?>)params.get(flag)).get("value")),"Values after reopen");
            edt(()->{TopComponent.getRegistry().getActivated().close();return null;});
            report.println("PASS scalar types, validation, native history and reopen: "+definition+", immediate="+immediate);
        }
    }

    private static void testMaterial(McpSyncClient client, Path root, ProjectAssetManager manager,
            PrintWriter report) throws Exception {
        testMaterialDocuments(client,root,manager,report);
        testMaterialMaps(client,root,manager,report);
        testMaterialScalars(client,root,manager,report);
        var path = root.resolve("Paint.j3m");
        String source = "Material Paint : Common/MatDefs/Misc/Unshaded.j3md {\n"
                + " MaterialParameters {\n  Color : 1 0 0 1\n }\n}\n";
        Files.writeString(path, source);
        FileUtil.refreshFor(path.toFile());
        var data = (JMEMaterialDataObject) DataObject.find(FileUtil.toFileObject(path.toFile()));
        data.getLookupContents().add(manager);
        edt(() -> { new MaterialOpenSupport(data.getPrimaryEntry()).open(); return null; });
        await(() -> edt(() -> {
            var active = TopComponent.getRegistry().getActivated();
            return active != null && active.getLookup().lookup(JMEMaterialDataObject.class) == data;
        }), "Material Editor did not activate fixture");
        var saved = call(client, "get_active_material", Map.of());
        check("Paint.j3m".equals(saved.get("asset")) && "Paint".equals(saved.get("name"))
                && "Common/MatDefs/Misc/Unshaded.j3md".equals(saved.get("definition")), "Material identity");
        var params = (Map<?, ?>) saved.get("parameters");
        var red = (Map<?, ?>) params.get("Color");
        check("Vector4".equals(red.get("type")) && "1.0 0.0 0.0 1.0".equals(red.get("value")), "Typed red color");
        var editor = edt(() -> TopComponent.getRegistry().getActivated());
        var toggle = edt(() -> findSaveToggle(editor));
        check(toggle != null, "Missing save-immediately control");
        for (boolean immediate : List.of(false, true)) {
            edt(() -> {
                if (toggle.isSelected() != immediate) toggle.doClick();
                return null;
            });
            var baseline = Files.readString(path);
            int r = immediate ? 1 : 0;
            int g = 1 - r;
            var args = Map.<String,Object>of("parameter", "Color", "rgba", List.of(r,g,0,1));
            try {
                check(Boolean.TRUE.equals(Probe.invoke(client,new CallToolRequest("set_material_color",
                        Map.of("parameter","ColorMap","rgba",List.of(r,g,0,1)))).isError()), "Reject texture slot");
                call(client, "set_material_color", args);
                verifyColor(client, editor, g == 1);
                check(immediate == !baseline.equals(Files.readString(path)), "Save-immediately behavior");
                edt(() -> { editor.getUndoRedo().undo(); return null; });
                verifyColor(client, editor, g == 0);
                edt(() -> { editor.getUndoRedo().redo(); return null; });
                verifyColor(client, editor, g == 1);
            } finally {
                edt(() -> {
                    var cookie = data.getLookup().lookup(org.openide.cookies.SaveCookie.class);
                    if (cookie != null) cookie.save();
                    return null;
                });
            }
            check(Files.readString(path).contains(r + ".0 " + g + ".0 0.0 1.0"), "Color persisted");
        }
        edt(() -> { editor.close(); new MaterialOpenSupport(data.getPrimaryEntry()).open(); return null; });
        await(() -> edt(() -> {
            var active = TopComponent.getRegistry().getActivated();
            return active != null && active.getLookup().lookup(JMEMaterialDataObject.class) == data;
        }), "Material did not reopen");
        verifyColor(client, edt(() -> TopComponent.getRegistry().getActivated()), false);
        report.println("PASS Material Editor color, rendered preview, Undo/Redo, both save modes and reopen");
        testMaterialRender(client,root,manager,report);
        MaterialWorkflowProbe.run(client,root,manager,report);
    }

    private static void testMaterialRender(McpSyncClient client, Path root, ProjectAssetManager manager, PrintWriter report) throws Exception {
        var editor = edt(() -> TopComponent.getRegistry().getActivated());
        var path = root.resolve("Paint.j3m");
        var baseline = call(client,"get_active_material",Map.of()).get("renderState");
        var states = Map.<String,Object>of("Wireframe",true,"ColorWrite",false,"DepthWrite",false,"DepthTest",false,
                "FaceCull","Front","Blend","Alpha","PolyOffset",List.of(2.5,-1.5));
        call(client,"set_material_render_state",states);
        check(states.equals(call(client,"get_active_material",Map.of()).get("renderState")),"Seven parsed render states");
        check(ConstructionProbe.rejected(client,"set_material_render_state",Map.of("Blend","Unknown","Wireframe",false)),"Reject invalid state batch");
        edt(()->{editor.getUndoRedo().undo();return null;});
        check(baseline.equals(call(client,"get_active_material",Map.of()).get("renderState")),"Undo all seven states together");
        edt(()->{editor.getUndoRedo().redo();return null;});
        call(client,"save_material",Map.of());
        String saved = Files.readString(path);
        for(String literal:List.of("Wireframe On","DepthWrite Off","DepthTest Off","ColorWrite Off","FaceCull Front","Blend Alpha","PolyOffset 2.5 -1.5"))
            check(saved.contains(literal),"Saved "+literal);
        call(client,"close_material",Map.of());
        call(client,"open_material",Map.of("project",manager.getAssetFolder().getPath(),"asset","Paint.j3m"));
        check(states.equals(call(client,"get_active_material",Map.of()).get("renderState")),"Reopened render states");
        // Re-enable color and depth before comparing silhouettes.
        call(client,"set_material_render_state",Map.of("ColorWrite",true,"Wireframe",false,"DepthWrite",true,
                "DepthTest",true,"FaceCull","Back","Blend","Off","PolyOffset",List.of(0,0)));
        call(client,"save_material",Map.of());
        var silhouettes = new java.util.HashSet<Integer>();
        for(String shape:List.of("Sphere","Box","Quad","Teapot")){
            call(client,"set_material_preview",Map.of("shape",shape,"pbr",true,"animation",true));
            var settings = call(client,"get_material_preview",Map.of());
            check(settings.equals(Map.of("shape",shape,"pbr",true,"animation",true)),"Native preview controls "+shape);
            var reply = invoke(client,new CallToolRequest("capture_material_preview",Map.of()));
            check(!Boolean.TRUE.equals(reply.isError()),"Capture "+shape+" "+(Boolean.TRUE.equals(reply.isError())?reply.content():""));
            var png = (io.modelcontextprotocol.spec.McpSchema.ImageContent)reply.content().getFirst();
            var bytes = java.util.Base64.getDecoder().decode(png.data());
            var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            check(image.getWidth()>64 && image.getHeight()>64,"Native thumbnail size");
            int red = 0;
            for(int y=0;y<image.getHeight();y++) for(int x=0;x<image.getWidth();x++){
                int rgb=image.getRGB(x,y);
                if(((rgb>>16)&255)>((rgb>>8)&255)+50) red++;
            }
            check(red>100 && silhouettes.add(red),"Distinct visible "+shape);
            check(!Boolean.TRUE.equals(call(client,"get_active_material",Map.of()).get("modified")),"Preview controls keep document clean");
        }
        call(client,"set_material_preview",Map.of("animation",false,"pbr",false));
        var broken=root.resolve("MissingShader.j3md");
        Files.writeString(broken,"MaterialDef MissingShader {\n MaterialParameters {\n }\n Technique {\n VertexShader GLSL100: MissingShader.vert\n FragmentShader GLSL100: MissingShader.frag\n }\n}\n");
        FileUtil.refreshFor(broken.toFile());
        call(client,"change_material_definition",Map.of("definition","MissingShader.j3md","onIncompatible","drop"));
        check(ConstructionProbe.rejected(client,"capture_material_preview",Map.of()),"Missing shader produces error instead of previous pixels");
        var current = edt(()->TopComponent.getRegistry().getActivated());
        edt(()->{current.getUndoRedo().undo();return null;});
        check(!Boolean.TRUE.equals(invoke(client,new CallToolRequest("capture_material_preview",Map.of())).isError()),"Preview recovers after shader error");
        String project = manager.getAssetFolder().getPath();
        call(client,"create_material",Map.of("project",project,"asset","ProbeMetal.j3m","definition","Common/MatDefs/Light/PBRLighting.j3md"));
        call(client,"set_material_scalar",Map.of("parameter","Metallic","value",1));
        call(client,"set_material_scalar",Map.of("parameter","Roughness","value",0.25));
        call(client,"set_material_preview",Map.of("pbr",false));
        String plain = thumbnail(client);
        call(client,"set_material_preview",Map.of("pbr",true));
        check(!plain.equals(thumbnail(client)),"Environment changes PBR pixels");
        call(client,"close_material",Map.of("onModified","discard"));

        String vert = "attribute vec3 inPosition; uniform mat4 g_WorldViewProjectionMatrix; void main(){ gl_Position=g_WorldViewProjectionMatrix*vec4(inPosition,1.0); }";
        String frag = "uniform float g_Time; void main(){ gl_FragColor=vec4(0.5+0.5*sin(5.0*g_Time),0.0,0.0,1.0); }";
        Path vertex=root.resolve("MissingShader.vert"), fragment=root.resolve("MissingShader.frag");
        Files.writeString(vertex,vert);
        Files.writeString(fragment,"this is invalid GLSL");
        Files.writeString(broken,Files.readString(broken).replace(" Technique {"," Technique {\n WorldParameters {\n WorldViewProjectionMatrix\n Time\n }"));
        FileUtil.refreshFor(vertex.toFile(),fragment.toFile(),broken.toFile());
        call(client,"create_material",Map.of("project",project,"asset","Pulse.j3m","definition","MissingShader.j3md"));
        check(ConstructionProbe.rejected(client,"capture_material_preview",Map.of()),"Shader compilation failure");
        Files.writeString(fragment,frag);
        FileUtil.refreshFor(fragment.toFile());
        call(client,"set_material_preview",Map.of("shape","Box","animation",true));
        String firstFrame = thumbnail(client);
        await(()->!firstFrame.equals(thumbnail(client)),"Animated shader did not change pixels");
        call(client,"set_material_preview",Map.of("animation",false));
        call(client,"close_material",Map.of());
        report.println("PASS seven persisted render states, atomic undo, four distinct native thumbnails, PBR lighting, animated shader pixels, missing and invalid shader recovery");
    }

    private static String thumbnail(McpSyncClient client) {
        var reply=invoke(client,new CallToolRequest("capture_material_preview",Map.of()));
        check(!Boolean.TRUE.equals(reply.isError()),"Thumbnail: "+(Boolean.TRUE.equals(reply.isError())?reply.content():""));
        return ((io.modelcontextprotocol.spec.McpSchema.ImageContent)reply.content().getFirst()).data();
    }

    private static void verifyColor(McpSyncClient client, TopComponent editor, boolean green) throws Exception {
        var params = (Map<?,?>) call(client, "get_active_material", Map.of()).get("parameters");
        var expected = green ? "0.0 1.0 0.0 1.0" : "1.0 0.0 0.0 1.0";
        check(expected.equals(((Map<?,?>) params.get("Color")).get("value")), "Editor color " + expected);
        await(() -> edt(() -> previewMatches(editor, green)), "Preview did not render " + expected);
    }

    private static boolean previewMatches(Container parent, boolean green) {
        for (Component component : parent.getComponents()) {
            if (component instanceof javax.swing.JLabel label && label.getIcon() instanceof javax.swing.ImageIcon icon
                    && icon.getImage() instanceof java.awt.image.BufferedImage image && image.getWidth() > 64) {
                int rgb = image.getRGB(image.getWidth()/2, image.getHeight()/2);
                int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255;
                if (green ? g > r + 50 : r > g + 50) return true;
            }
            if (component instanceof Container child && previewMatches(child, green)) return true;
        }
        return false;
    }
    private static JCheckBox findSaveToggle(Container parent) {
        for (Component component : parent.getComponents()) {
            if (component instanceof JCheckBox box && "save immediately".equalsIgnoreCase(box.getText())) return box;
            if (component instanceof Container child) {
                var found = findSaveToggle(child);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static final java.util.Set<String> successful=new java.util.concurrent.ConcurrentSkipListSet<>();
    static io.modelcontextprotocol.spec.McpSchema.CallToolResult invoke(McpSyncClient client,CallToolRequest request) {
        var reply=client.callTool(request);
        if(!Boolean.TRUE.equals(reply.isError())) successful.add(request.name());
        return reply;
    }
    static Map<?, ?> call(McpSyncClient client, String name, Map<String, Object> args) throws Exception {
        var result = Probe.invoke(client,new CallToolRequest(name, args));
        check(!Boolean.TRUE.equals(result.isError()), name + ": " + result.content());
        return McpJsonDefaults.getMapper().readValue(((TextContent) result.content().getFirst()).text(), Map.class);
    }

    static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        EventQueue.invokeLater(task);
        return task.get(20, TimeUnit.SECONDS);
    }

    private static void await(Callable<Boolean> ready, String message) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            if (ready.call()) return;
            Thread.sleep(100);
        }
        throw new AssertionError(message);
    }

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
