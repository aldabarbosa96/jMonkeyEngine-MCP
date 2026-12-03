package qa;

import com.jme3.export.binary.BinaryExporter;
import com.jme3.gde.core.assets.BinaryModelDataObject;
import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.sceneexplorer.nodes.actions.*;
import com.jme3.gde.core.undoredo.SceneUndoRedoManager;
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
                        testTerrain(client, app, root, manager, report);
                    }
                    if(!Boolean.getBoolean("jme.qa.processingOnly") && !Boolean.getBoolean("jme.qa.mediaOnly")){
                        ReliabilityProbe.run(client,app,manager,root,report);
                        var expected=new java.util.TreeSet<String>();
                        client.listTools().tools().forEach(t->expected.add(t.name()));
                        if(Boolean.getBoolean("jme.qa.sceneComposerOnly")) expected.remove("get_active_terrain");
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
        var terrain = new com.jme3.terrain.geomipmap.TerrainQuad("Hills", 9, 17, new float[17 * 17]);
        var material = new com.jme3.material.Material(manager, "Common/MatDefs/Terrain/TerrainLighting.j3md");
        var texture = manager.loadTexture("Soil.png");
        material.setTexture("AlphaMap", texture);
        material.setTexture("DiffuseMap", texture);
        material.setFloat("DiffuseMap_0_scale", 4f);
        terrain.setMaterial(material);
        var parent = new Node("Landscape");
        parent.attachChild(terrain);
        BinaryExporter.getInstance().save(parent, path.toFile());
        var original = Files.readAllBytes(path);
        FileUtil.refreshFor(path.toFile());
        var data = (BinaryModelDataObject) DataObject.find(FileUtil.toFileObject(path.toFile()));
        data.getLookupContents().add(manager);
        edt(() -> {
            var action = (org.openide.util.ContextAwareAction) org.openide.awt.Actions.forID(
                    "Terrain", "com.jme3.gde.terraineditor.EditTerrainAction");
            action.createContextAwareInstance(org.openide.util.lookup.Lookups.singleton(data)).actionPerformed(null);
            return null;
        });
        await(() -> {
            var current = edt(app::getCurrentSceneRequest);
            return current != null && current.getDataObject() == data
                    && app.enqueue(current::isDisplayed).get(5, TimeUnit.SECONDS);
        }, "Terrain Editor did not open fixture");
        var result = call(client, "get_active_terrain", Map.of());
        check("Landscape.j3o".equals(result.get("asset")) && "Hills".equals(result.get("name"))
                && Integer.valueOf(17).equals(result.get("size")), "Terrain identity and size: " + result);
        var layers = (List<?>) result.get("layers");
        check(layers.size() == 1, "Expected one active terrain texture layer");
        var layer = (Map<?,?>) layers.getFirst();
        check(Integer.valueOf(0).equals(layer.get("index")) && "Soil.png".equals(layer.get("diffuse"))
                && layer.get("normal") == null && Double.valueOf(4).equals(layer.get("scale")), "Terrain layer: " + layer);
        check(!data.isModified() && java.util.Arrays.equals(original, Files.readAllBytes(path)), "Read-only terrain");
        report.println("PASS Terrain Editor native open, size, layers, context and read-only inspection");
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
