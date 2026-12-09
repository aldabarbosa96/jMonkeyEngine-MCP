package com.jme3.gde.mcp;

import com.jme3.gde.core.assets.AssetData;
import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.gde.core.undoredo.AbstractUndoableSceneEdit;
import com.jme3.gde.core.undoredo.SceneUndoRedoManager;
import com.jme3.gde.scenecomposer.SceneComposerTopComponent;
import com.jme3.gde.core.sceneviewer.SceneViewerTopComponent;
import com.jme3.gde.core.sceneexplorer.SceneExplorerTopComponent;
import com.jme3.gde.core.sceneexplorer.nodes.AbstractSceneExplorerNode;
import com.jme3.material.Material;
import com.jme3.math.*;
import com.jme3.scene.*;

import java.awt.EventQueue;
import java.util.*;
import java.util.concurrent.*;
import org.openide.filesystems.FileObject;
import org.openide.util.Lookup;

final class SceneTools implements ToolCatalog.Handler {
    // Accessed only from the render thread. IDs never enter the saved asset.
    private final Map<Spatial, String> ids = new WeakHashMap<>();

    private final SceneDocuments documents = new SceneDocuments();
    private final SceneBatch batch = new SceneBatch();
    private java.lang.ref.WeakReference<SceneRequest> idScene = new java.lang.ref.WeakReference<>(null);
    private final SceneControls controls = new SceneControls();
    private final SceneProperties properties = new SceneProperties();

    @Override public Object call(String name, Map<String, Object> args) throws Exception {
        SceneApplication app = onEdt(SceneApplication::getApplication);
        if (SceneDocuments.TOOLS.contains(name) || name.equals("list_assets") && args.containsKey("project"))
            return documents.call(app,name,args);
        SceneRequest scene = onEdt(() -> {
            var current = app.getCurrentSceneRequest();
            if (current == null || !(current.getRequester() instanceof SceneComposerTopComponent)
                    || current.getDataObject() == null) throw new IllegalStateException("Open a scene in Scene Composer");
            return current;
        });
        render(app,() -> {
            requireActive(app,scene);
            if (idScene.get()!=scene) { ids.clear(); idScene=new java.lang.ref.WeakReference<>(scene); }
            return null;
        });
        if (name.equals("get_scene_history") || name.equals("undo_scene") || name.equals("redo_scene")) return onEdt(() -> {
            requireActive(app,scene);
            if (args.containsKey("root")) render(app,() -> {
                if (find((Node)scene.getRootNode(),string(args,"root"))!=scene.getRootNode()) throw new IllegalStateException("Scene changed");
                return null;
            });
            var h=sceneHistory();
            if (name.equals("undo_scene")) h.undo();
            if (name.equals("redo_scene")) h.redo();
            return Map.of("canUndo",h.canUndo(),"canRedo",h.canRedo(),"undoLabel",h.getUndoPresentationName(),"redoLabel",h.getRedoPresentationName());
        });
        if (name.equals("set_scene_selection")) return selection(app,scene,args);
        if (name.equals("pick_scene_object")) return render(app,() -> {
            requireActive(app,scene);
            var hit=SceneManipulation.pick(app,scene,args);
            if (hit==null) return Map.of("hit",false);
            var v=hit.getContactPoint();
            return Map.of("hit",true,"id",id(hit.getGeometry()),"point",List.of(v.x,v.y,v.z));
        });
        if (name.equals("frame_object")) return render(app,() -> {
            requireActive(app,scene);
            var target=find((Node)scene.getRootNode(),string(args,"id"));
            var bound=target.getWorldBound();
            var center=bound==null ? target.getWorldTranslation() : bound.getCenter();
            var camera=((SceneComposerTopComponent)scene.getRequester()).getComposerCameraController();
            var c=camera.getCamera();
            float radius=bound instanceof com.jme3.bounding.BoundingBox box ? box.getExtent(null).length()
                    : bound instanceof com.jme3.bounding.BoundingSphere sphere ? sphere.getRadius() : 1;
            float viewScale=Math.min(c.getFrustumRight(),c.getFrustumTop());
            if (c.isParallelProjection()) {
                float factor=Math.max(.1f,radius)*1.1f/viewScale;
                c.setFrustum(c.getFrustumNear(),c.getFrustumFar(),c.getFrustumLeft()*factor,c.getFrustumRight()*factor,
                        c.getFrustumTop()*factor,c.getFrustumBottom()*factor);
            }
            float distance=c.isParallelProjection()?Math.max(1,radius*2):Math.max(.1f,radius)*(1+c.getFrustumNear()/viewScale);
            c.setLocation(center.subtract(c.getDirection().mult(distance)));
            camera.doSetCamFocus(center.clone());
            return Map.of("id",id(target));
        });
        if (name.equals("get_viewer_display") || name.equals("set_viewer_display")) return onEdt(() -> {
            requireActive(app,scene);
            var viewer=SceneViewerTopComponent.findInstance();
            var display=viewer.displayOptions();
            for (var entry:args.entrySet()) if (!(entry.getValue() instanceof Boolean) || !display.containsKey(entry.getKey()))
                throw new IllegalArgumentException("Invalid display option "+entry.getKey());
            args.forEach((key,value) -> viewer.setDisplayOption(key,(Boolean)value));
            render(app,() -> { requireActive(app,scene); return null; });
            return viewer.displayOptions();
        });
        if (name.equals("scene_batch") && "copy".equals(args.get("action"))) return render(app,() -> {
            requireActive(app,scene);
            var selected=targets(scene,args,false);
            batch.copy(selected);
            return Map.of("copied",selected.size());
        });
        if (name.equals("get_physics_preview") || name.equals("set_physics_preview"))
            return SceneControls.preview(app,scene,name,args);
        if (ViewportTools.NAMES.contains(name)) return ViewportTools.call(app,scene,name,args);
        if (name.equals("list_assets")) {
            render(app, () -> { requireActive(app, scene); return null; });
            var folder = scene.getManager().getAssetFolder();
            if (folder == null) throw new IllegalStateException("Project has no asset directory");
            var paths = new TreeSet<String>();
            for (var files = folder.getChildren(true); files.hasMoreElements();) {
                FileObject file = files.nextElement();
                if (file.isData()) paths.add(scene.getManager().getRelativeAssetPath(file.getPath()));
            }
            return paths;
        }
        if (name.equals("take_screenshot")) return ViewportCapture.capture(app, scene);
        if (name.equals("get_scene_dependencies")) return onEdt(() -> {
            requireActive(app,scene);
            var data=scene.getDataObject().getLookup().lookup(AssetData.class);
            if (data==null) throw new IllegalStateException("Scene has no asset document");
            var links=render(app,() -> {
                var result=new ArrayList<Map<String,Object>>();
                scene.getRootNode().depthFirstTraversal(s -> {
                    if (s instanceof AssetLinkNode link) for (var key:link.getAssetLoaderKeys())
                        result.add(Map.of("owner",id(s),"type","model","asset",key.getName()));
                    if (s instanceof Geometry g && g.getMaterial()!=null && g.getMaterial().getAssetName()!=null)
                        result.add(Map.of("owner",id(s),"type","material","asset",g.getMaterial().getAssetName()));
                });
                return result;
            });
            return Map.of("references",links,"loaded",data.getAssetKeyList().stream().map(k -> k.getName()).distinct().sorted().toList(),
                    "missingAtLoad",data.getFailedList().stream().map(k -> k.getName()).distinct().sorted().toList());
        });
        if (name.equals("list_scene_processors")) return onEdt(() -> {
            requireActive(app,scene);
            var owner=render(app,()->args.containsKey("id") ? find((Node)scene.getRootNode(),string(args,"id")) : scene.getRootNode());
            return SceneProcessing.catalog(scene,owner);
        });
        if (name.equals("get_scene_tree")) return render(app, () -> {
            requireActive(app, scene);
            if(args.isEmpty()) return tree(scene.getRootNode());
            int limit=pageNumber(args,"limit",64,1,256);
            int offset=pageNumber(args,"offset",0,0,Integer.MAX_VALUE);
            Spatial parent=args.containsKey("parent") ? find((Node)scene.getRootNode(),string(args,"parent")) : scene.getRootNode();
            List<Spatial> children=parent instanceof Node n ? n.getChildren() : List.of();
            var items=new ArrayList<>();
            int start=Math.min(offset,children.size()),end=start+Math.min(limit,children.size()-start);
            for(Spatial child:children.subList(start,end)) items.add(summary(child));
            return Map.of("parent",id(parent),"items",items,"offset",start,"nextOffset",end,"total",children.size());
        });
        if (name.equals("animation_track_visibility")) return onEdt(() -> {
            var owner=render(app,() -> { requireActive(app,scene); return find((Node)scene.getRootNode(),string(args,"id")); });
            var changes=new HashMap<String,Boolean>();
            for (String key:List.of("bone","audio","effect")) if (args.containsKey(key)) changes.put(key,(Boolean)args.get(key));
            return scene.getJmeNode().getChild(owner).animationTrackVisibility(changes);
        });
        if (name.equals("get_property_sheet")) return onEdt(() -> {
            var target = render(app, () -> {
                requireActive(app, scene);
                return find((Node)scene.getRootNode(), string(args,"id"));
            });
            return ExplorerSheets.inspect(app,scene,target,args);
        });
        if (name.equals("preview_controls") || name.equals("preview_motion_path")) return onEdt(() -> {
            var target=render(app,() -> {
                requireActive(app,scene);
                return find((Node)scene.getRootNode(),string(args,"id"));
            });
            if (name.equals("preview_controls")) {
                if (!(args.get("enabled") instanceof Boolean enabled)) throw new IllegalArgumentException("Expected boolean enabled");
                return Map.of("affected",render(app,() -> SceneControls.previewBranch(target,enabled)));
            }
            String action=string(args,"action");
            var motion=render(app,() -> {
                if (!(controls.find(target,string(args,"controlId")) instanceof com.jme3.cinematic.events.MotionEvent m))
                    throw new IllegalArgumentException("Select a motion path control");
                switch (action) {
                    case "play" -> m.play();
                    case "stop" -> m.stop();
                    case "show","hide" -> {}
                    default -> throw new IllegalArgumentException("Unknown preview action");
                }
                return m;
            });
            if (action.equals("show") || action.equals("hide")) {
                var owner=scene.getJmeNode().getChild(target);
                if (owner!=null) for (var c:owner.getChildren().getNodes(true)) {
                    if (!(c instanceof com.jme3.gde.core.sceneexplorer.nodes.JmeMotionEvent event) || event.getMotionEvent()!=motion) continue;
                    for (var child:c.getChildren().getNodes(true)) if (child instanceof com.jme3.gde.core.sceneexplorer.nodes.JmeMotionPath path) {
                        if (action.equals("show")) path.enableDebugShapes(); else path.disableDebugShapes();
                        return Map.of("action",action);
                    }
                }
                throw new IllegalStateException("Motion path unavailable in Scene Explorer");
            }
            return Map.of("action",action);
        });
        if (name.equals("get_object_properties")) return render(app, () -> {
            requireActive(app, scene);
            var target = find((Node) scene.getRootNode(), string(args, "id"));
            if (args.containsKey("property")) {
                if (args.containsKey("controlId")==args.containsKey("key")) throw new IllegalArgumentException("Choose a controlId or user-data key");
                Object bean=args.containsKey("controlId") ? controls.find(target,string(args,"controlId")) : target.getUserData(string(args,"key"));
                return Map.of("projectProperties",ProjectTypes.inspectPath(scene.getManager(),bean,string(args,"property")));
            }
            var result = properties.inspect(scene.getManager(),id(target), target);
            result.put("controls", controls.inspect(scene.getManager(),target));
            SceneMedia.inspect(target,result,scene.getManager());
            SceneAnimation.inspect(target,result);
            SceneProcessing.inspect(target,result);
            return result;
        });
        if (name.equals("preview_animation")) return render(app, () -> {
            requireActive(app,scene);
            return SceneAnimation.preview(app,scene,find((Node)scene.getRootNode(),string(args,"id")),args);
        });
        if (name.equals("preview_audio") || name.equals("preview_particles")) return render(app, () -> {
            requireActive(app, scene);
            var target = find((Node)scene.getRootNode(), string(args,"id"));
            return SceneMedia.preview(name,app,scene,target,string(args,"action"));
        });
        if (name.equals("get_selection")) return onEdt(() -> {
            var selected = Arrays.stream(SceneExplorerTopComponent.findInstance().getExplorerManager().getSelectedNodes())
                    .map(node -> node.getLookup().lookup(Spatial.class)).filter(Objects::nonNull).toList();
            return render(app, () -> {
                requireActive(app, scene);
                Node root = (Node) scene.getRootNode();
                return Map.of("ids", selected.stream().filter(s -> s == root || s.hasAncestor(root))
                        .map(this::id).toList());
            });
        });
        if (name.equals("select_object")) return onEdt(() -> {
            String id = string(args, "id");
            var target = render(app, () -> {
                requireActive(app, scene);
                return find((Node) scene.getRootNode(), id);
            });
            var root = scene.getJmeNode();
            AbstractSceneExplorerNode node = target == scene.getRootNode() ? root : root.getChild(target);
            if (node == null) throw new IllegalStateException("Object unavailable in Scene Explorer");
            if (args.containsKey("lightId")) {
                var key=string(args,"lightId");
                var light=render(app,() -> {
                    for (var candidate:target.getLocalLightList()) if (properties.id(candidate).equals(key)) return candidate;
                    throw new IllegalArgumentException("Unknown light on this object");
                });
                node=Arrays.stream(node.getChildren().getNodes(true))
                        .filter(n -> n.getLookup().lookup(com.jme3.light.Light.class)==light && n instanceof AbstractSceneExplorerNode)
                        .map(n -> (AbstractSceneExplorerNode)n).findFirst()
                        .orElseThrow(() -> new IllegalStateException("Light unavailable in Scene Explorer"));
            }
            var viewer = SceneViewerTopComponent.findInstance();
            viewer.requestActive();
            viewer.setActivatedNodes(new org.openide.nodes.Node[]{node});
            SceneExplorerTopComponent.findInstance().setSelectedNode(new AbstractSceneExplorerNode[]{node});
            return args.containsKey("lightId") ? Map.of("id",id,"lightId",args.get("lightId")) : Map.of("id",id);
        });
        if (name.equals("save_scene")) {
            var asset = onEdt(() -> editableAsset(scene));
            return render(app, () -> {
                requireActive(app, scene);
                try {
                    asset.saveAsset();
                } catch (java.io.IOException ex) {
                    // The native writer clears the dirty flag even when I/O fails.
                    EventQueue.invokeLater(() -> scene.getDataObject().setModified(true));
                    throw ex;
                }
                return Map.of("saved", scene.getDataObject().getPrimaryFile().getNameExt());
            });
        }

        Material material = name.equals("assign_material") ? loadMaterial(scene,string(args,"asset")) : null;
        ProbeBake.Result bake;
        if (name.equals("bake_light_probe")) {
            var owner = render(app, () -> {
                requireActive(app,scene);
                Spatial target = find((Node)scene.getRootNode(),string(args,"id"));
                requireEditableInstance(target);
                return target;
            });
            var previous = args.containsKey("lightId") ? render(app, () -> properties.probe(owner,string(args,"lightId"))) : null;
            bake = ProbeBake.generate(app,scene,owner,previous,args);
        } else bake = null;
        SceneProcessing.Prepared processing=null;
        if (name.equals("process_scene")) {
            var owner=render(app,()->find((Node)scene.getRootNode(),string(args,"id")));
            if (!SceneProcessing.OPERATIONS.contains(string(args,"operation"))) throw new IllegalArgumentException("Unknown processor");
            if ("cancel".equals(args.get("phase"))) return Map.of("cancelled",true);
            processing=SceneProcessing.prepare(app,scene,owner,args,this::id);
            if ("plan".equals(args.get("phase"))) return processing.change().result();
        }
        SceneRequests.commit();
        var prepared=processing;
        Spatial child = switch (name) {
            case "add_audio_node", "add_particle_emitter", "replace_audio_clip" -> SceneMedia.create(name,scene,args);
            case "link_model","replace_model_link" -> linkedModel(scene,string(args,"asset"),name.equals("replace_model_link"));
            case "add_model" -> loadModel(scene, string(args, "asset"));
            case "create_primitive" -> PrimitiveFactory.create(scene, args);
            default -> null;
        };
        // The EDT owns scene changes and the undo stack. Complete each short render
        // transaction before publishing its undo record or accepting a scene switch.
        return onEdt(() -> {
            if (app.getCurrentSceneRequest() != scene) throw new IllegalStateException("Scene changed");
            var manager = sceneHistory();
            var asset = editableAsset(scene);
            if (prepared!=null || SceneAnimation.EDITS.contains(name) || SceneMedia.EDITS.contains(name) || SceneControls.EDITS.contains(name) || SceneProperties.EDITS.contains(name) || name.equals("replace_model_link") || material != null || bake != null) {
                var target = render(app, () -> find((Node) scene.getRootNode(), string(args, "id")));
                var explorer = target == scene.getRootNode() ? scene.getJmeNode() : scene.getJmeNode().getChild(target);
                if (explorer == null || explorer.isReadOnly()) throw new IllegalStateException("Object is read-only or unavailable in Scene Explorer");
            }
            Change change = render(app, () -> {
                requireActive(app, scene);
                var persistent=asset.loadAsset();
                if (persistent!=scene.getRootNode()) {
                    if (!(persistent instanceof Geometry g) || !Objects.equals(args.get("id"),id(g))
                            || Set.of("duplicate_object","delete_object","reparent_object").contains(name))
                        throw new IllegalStateException("Only properties of the persistent geometry can be edited in this document");
                }
                if(prepared!=null) prepared.verify().run();
                Change edit = prepared!=null ? prepared.change() : prepare(name, scene, args, child, material, bake);
                if (!Boolean.TRUE.equals(args.get("preview"))) edit.redo.run();
                return edit;
            });
            if (Boolean.TRUE.equals(args.get("preview"))) return change.result;
            manager.addEdit(scene, new AbstractUndoableSceneEdit() {
                @Override public String getPresentationName() { return name; }
                @Override public boolean canUndo() { return super.canUndo() && app.getCurrentSceneRequest() == scene; }
                @Override public boolean canRedo() { return super.canRedo() && app.getCurrentSceneRequest() == scene; }
                @Override public void sceneUndo() { change.undo.run(); }
                @Override public void sceneRedo() { change.redo.run(); }
                @Override public void awtUndo() { refresh(scene, change, true); }
                @Override public void awtRedo() { refresh(scene, change, false); }
            });
            refresh(scene, change, false);
            return change.result;
        });
    }

    private static AssetData editableAsset(SceneRequest scene) {
        var data = scene.getDataObject();
        var asset = data.getLookup().lookup(AssetData.class);
        if (asset == null || !data.getPrimaryFile().canWrite() || !data.getPrimaryFile().getExt().equalsIgnoreCase("j3o")) {
            throw new IllegalStateException("Open an editable .j3o scene");
        }
        return asset;
    }

    static void refresh(SceneRequest scene, Change change, boolean undo) {
        scene.getDataObject().setModified(true);
        var root = scene.getJmeNode();
        for (Spatial parent : change.parents) {
            var affected = parent == scene.getRootNode() ? root : root.getChild(parent);
            if (affected != null) {
                if (change.newMaterial != null && affected instanceof com.jme3.gde.core.sceneexplorer.nodes.JmeGeometry geometry) {
                    var before = undo ? change.newMaterial : change.oldMaterial;
                    var after = undo ? change.oldMaterial : change.newMaterial;
                    SceneExplorerTopComponent.findInstance().swapMaterialChangeListener(geometry,
                            before == null ? null : before.getAssetName(), after == null ? null : after.getAssetName());
                }
                if (change.properties) {
                    if (!Objects.equals(affected.getName(), parent.getName())) affected.setName(parent.getName());
                    affected.refreshProperties();
                }
                affected.refresh(false);
            }
        }
    }

    record Change(String id, List<Spatial> parents, Runnable redo, Runnable undo, boolean properties, Material oldMaterial, Material newMaterial,
            Map<String,Object> result) {
        Change(String id,List<Spatial> parents,Runnable redo,Runnable undo,boolean properties,Material before,Material after) {
            this(id,parents,redo,undo,properties,before,after,Map.of("id",id));
        }
        Change(String id, List<Spatial> parents, Runnable redo, Runnable undo, boolean properties) {
            this(id,parents,redo,undo,properties,null,null);
        }
        Change(String id, Node parent, Runnable redo, Runnable undo) {
            this(id, List.of(parent), redo, undo, false);
        }
    }

    private Change prepare(String name, SceneRequest scene, Map<String, Object> args, Spatial child, Material material, ProbeBake.Result bake) {
        Node root = (Node) scene.getRootNode();
        if (name.equals("transform_objects")) {
            if (args.containsKey("preview") && !(args.get("preview") instanceof Boolean)) throw new IllegalArgumentException("Expected boolean preview");
            return SceneManipulation.transform(SceneApplication.getApplication(),scene,targets(scene,args,true),args,this::id);
        }
        if (name.equals("scene_batch")) {
            String action=string(args,"action");
            boolean paste=action.equals("paste");
            if (paste==args.containsKey("ids")) throw new IllegalArgumentException("Provide ids only for source operations");
            Node dest=null;
            if (paste || action.equals("move")) dest=args.containsKey("parent") ? destination(root,args) : root;
            else if (args.containsKey("parent") || args.containsKey("index")) throw new IllegalArgumentException("Unexpected destination");
            Integer index=null;
            if (args.containsKey("index")) {
                if (!(args.get("index") instanceof Number n) || n.doubleValue()!=n.intValue()) throw new IllegalArgumentException("Expected integer index");
                index=n.intValue();
            }
            return batch.edit(action,scene,paste?List.of():targets(scene,args,true),dest,index,this::id);
        }
        if (name.equals("replace_model_link")) {
            Spatial target=find(root,string(args,"id"));
            requireEditableInstance(target);
            if (!(target instanceof AssetLinkNode link) || link.getAssetLoaderKeys().size()!=1 || link.getQuantity()>1)
                throw new IllegalArgumentException("Select a single-model link");
            var oldKey=link.getAssetLoaderKeys().getFirst();
            Spatial before=link.getQuantity()==0 ? null : link.getChild(0);
            var loaded=(AssetLinkNode)child;
            var newKey=loaded.getAssetLoaderKeys().getFirst();
            var after=loaded.getChild(0);
            loaded.detachLinkedChild(after,newKey);
            return new Change(id(link),link,() -> {
                if (before!=null) link.detachLinkedChild(before,oldKey); else link.removeLinkedChild(oldKey);
                link.attachLinkedChild(after,newKey);
            },() -> {
                link.detachLinkedChild(after,newKey);
                if (before!=null) link.attachLinkedChild(before,oldKey); else link.addLinkedChild(oldKey);
            });
        }
        if (name.equals("replace_audio_clip")) {
            Spatial owner=find(root,string(args,"id"));
            requireEditableInstance(owner);
            return SceneMedia.replaceClip(id(owner),owner,(com.jme3.audio.AudioNode)child);
        }
        if (child != null) {
            Node parent = args.containsKey("parent") ? destination(root,args) : root;
            if (parent instanceof AssetLinkNode) throw new IllegalArgumentException("Choose a local parent node");
            return new Change(id(child), parent, () -> parent.attachChild(child), child::removeFromParent);
        }
        if (name.equals("create_node")) {
            Node parent = args.containsKey("parent") ? destination(root, args) : root;
            if (parent instanceof AssetLinkNode) throw new IllegalArgumentException("Choose a local parent node");
            var group = new Node(string(args, "name"));
            return new Change(id(group), parent, () -> parent.attachChild(group), group::removeFromParent);
        }
        Spatial target = find(root, string(args, "id"));
        requireEditableInstance(target);
        if (name.equals("set_project_property")) {
            if (args.containsKey("controlId")==args.containsKey("key")) throw new IllegalArgumentException("Choose a controlId or user-data key");
            Object object=args.containsKey("controlId") ? controls.find(target,string(args,"controlId")) : target.getUserData(string(args,"key"));
            return ProjectTypes.edit(scene.getManager(),target,object,args);
        }
        if (SceneAnimation.EDITS.contains(name)) return SceneAnimation.edit(name,target,args,key -> find(root,key));
        if (SceneMedia.EDITS.contains(name)) return SceneMedia.edit(name,id(target),target,args,key -> find(root,key),scene.getManager());
        if (SceneControls.EDITS.contains(name)) return controls.edit(scene,name,target,args);
        if (bake != null) return ProbeBake.edit(properties,args,target,bake);
        if (material != null) {
            if (!(target instanceof Geometry g)) throw new IllegalArgumentException("Expected a geometry");
            var before = g.getMaterial();
            return new Change(id(g),List.of(g),() -> g.setMaterial(material),() -> g.setMaterial(before),true,before,material);
        }
        if (SceneProperties.EDITS.contains(name)) return properties.edit(scene,name, args, target);
        Node parent = target.getParent();
        if (name.equals("duplicate_object")) {
            if (target == root) throw new IllegalArgumentException("Select a child to duplicate");
            Spatial copy = target.clone();
            copy.move(1, 0, 1);
            return new Change(id(copy), parent, () -> parent.attachChild(copy), copy::removeFromParent);
        }
        if (name.equals("reparent_object")) {
            Node next = destination(root, args);
            if (target == root || next == target || (target instanceof Node group && next.hasAncestor(group)))
                throw new IllegalArgumentException("Cannot move the scene root or create a cycle");
            int last = next.getQuantity() - (parent == next ? 1 : 0);
            Object index = args.getOrDefault("index", last);
            if (!(index instanceof Number n) || !(n.doubleValue() >= 0 && n.doubleValue() <= last)
                    || n.doubleValue() != n.intValue()) throw new IllegalArgumentException("Invalid final sibling index");
            int oldIndex = parent.getChildIndex(target);
            int newIndex = n.intValue();
            if (parent == next && oldIndex == newIndex) throw new IllegalArgumentException("Object already at that position");
            return new Change(id(target), parent == next ? List.of(parent) : List.of(parent, next),
                    () -> move(target, next, newIndex), () -> move(target, parent, oldIndex), false);
        }
        if (name.equals("delete_object")) {
            if (target == root) throw new IllegalArgumentException("The scene root cannot be deleted");
            int index = parent.getChildIndex(target);
            return new Change(id(target), parent, target::removeFromParent,
                    () -> parent.attachChildAt(target, Math.min(index, parent.getQuantity())));
        }
        if (!name.equals("transform_object") || args.size() < 2) throw new IllegalArgumentException("Specify a transform");
        Transform before = target.getLocalTransform().clone();
        Transform after = before.clone();
        if (args.containsKey("translation")) after.setTranslation(vector(args.get("translation")));
        if (args.containsKey("rotation")) {
            var r = vector(args.get("rotation"));
            after.setRotation(new Quaternion().fromAngles(r.x, r.y, r.z));
        }
        if (args.containsKey("scale")) after.setScale(vector(args.get("scale")));
        return new Change(id(target), target == root ? root : parent,
                () -> target.setLocalTransform(after), () -> target.setLocalTransform(before));
    }

    private List<Spatial> targets(SceneRequest scene,Map<String,Object> args,boolean editable) {
        if (!(args.get("ids") instanceof List<?> list) || list.isEmpty()) throw new IllegalArgumentException("Supply nonempty ids");
        Node root=(Node)scene.getRootNode();
        var result=new LinkedHashSet<Spatial>();
        for (Object value:list) {
            if (!(value instanceof String key)) throw new IllegalArgumentException("Expected object ID");
            var item=find(root,key);
            if (item==root) throw new IllegalArgumentException("Select children of the document root");
            if (editable) requireEditableInstance(item);
            result.add(item);
        }
        return result.stream().filter(s -> result.stream().noneMatch(n -> n instanceof Node p && n!=s && s.hasAncestor(p))).toList();
    }

    private Object selection(SceneApplication app,SceneRequest scene,Map<String,Object> args) throws Exception {
        return onEdt(() -> {
            requireActive(app,scene);
            var explorer=SceneExplorerTopComponent.findInstance();
            String mode=(String)args.getOrDefault("mode","replace");
            if (!Set.of("replace","add","remove","clear").contains(mode)) throw new IllegalArgumentException("Invalid selection mode");
            var nodes=new LinkedHashSet<AbstractSceneExplorerNode>();
            if (mode.equals("add") || mode.equals("remove")) for (var n:explorer.getExplorerManager().getSelectedNodes())
                if (n instanceof AbstractSceneExplorerNode item) nodes.add(item);
            if (!mode.equals("clear")) {
                if (!(args.get("ids") instanceof List<?> list)) throw new IllegalArgumentException("Supply ids");
                for (Object key:list) {
                    var item=render(app,() -> find((Node)scene.getRootNode(),(String)key));
                    var n=item==scene.getRootNode()?scene.getJmeNode():scene.getJmeNode().getChild(item);
                    if (n==null) throw new IllegalStateException("Object unavailable in Scene Explorer");
                    if (mode.equals("remove")) nodes.remove(n); else nodes.add(n);
                }
            }
            var selection=nodes.toArray(AbstractSceneExplorerNode[]::new);
            var viewer=SceneViewerTopComponent.findInstance();
            viewer.requestActive();
            viewer.setActivatedNodes(selection);
            explorer.setSelectedNode(selection);
            if (selection.length==0) ((SceneComposerTopComponent)scene.getRequester()).getToolController().updateSelection(null);
            return Map.of("count",selection.length);
        });
    }

    private Node destination(Node root, Map<String,Object> args) {
        var parent = find(root,string(args,"parent"));
        requireEditableInstance(parent);
        if (parent instanceof Node node && !(parent instanceof AssetLinkNode)) return node;
        throw new IllegalArgumentException("The destination must be a Node");
    }

    private static void move(Spatial target, Node parent, int index) {
        target.removeFromParent();
        parent.attachChildAt(target, Math.min(index, parent.getQuantity()));
    }

    static void requireEditableInstance(Spatial target) {
        if (linkedContent(target)) throw new IllegalArgumentException("Edit the linked model in its own document");
    }

    private static boolean linkedContent(Spatial target) {
        for (Node p = target.getParent(); p != null; p = p.getParent()) if (p instanceof AssetLinkNode) return true;
        return false;
    }

    private static Material loadMaterial(SceneRequest scene, String key) {
        if (!Arrays.asList(scene.getManager().getMaterials(false)).contains(key))
            throw new IllegalArgumentException("Choose a project .j3m material");
        var worker = Thread.currentThread();
        var previous = worker.getContextClassLoader();
        try {
            worker.setContextClassLoader(Lookup.getDefault().lookup(ClassLoader.class));
            return scene.getManager().loadMaterial(key);
        } finally { worker.setContextClassLoader(previous); }
    }

    private static AssetLinkNode linkedModel(SceneRequest scene,String key,boolean reload) {
        String current = scene.getManager().getRelativeAssetPath(scene.getDataObject().getPrimaryFile().getPath());
        if (current.equalsIgnoreCase(key)) throw new IllegalArgumentException("Cannot link a scene to itself");
        if (reload && Arrays.asList(scene.getManager().getModels(false)).contains(key))
            scene.getManager().deleteFromCache(new com.jme3.asset.ModelKey(key));
        Spatial loaded = loadModel(scene,key);
        loaded.depthFirstTraversal(s -> {
            if (s instanceof AssetLinkNode n && n.getAssetLoaderKeys().stream().anyMatch(k -> current.equalsIgnoreCase(k.getName())))
                throw new IllegalArgumentException("Model link would introduce a cycle");
        });
        var link = new AssetLinkNode();
        link.setName(key);
        link.attachLinkedChild(loaded,new com.jme3.asset.ModelKey(key));
        return link;
    }

    private static Spatial loadModel(SceneRequest scene, String key) {
        if (!Arrays.asList(scene.getManager().getModels(false)).contains(key)) {
            throw new IllegalArgumentException("Choose a .j3o model from the project's assets");
        }
        return scene.getManager().loadModel(key);
    }

    private String id(Spatial spatial) {
        return ids.computeIfAbsent(spatial, ignored -> UUID.randomUUID().toString());
    }

    private Spatial find(Node root, String id) {
        for (var entry : ids.entrySet()) {
            Spatial spatial = entry.getKey();
            if (entry.getValue().equals(id) && (spatial == root || spatial.hasAncestor(root))) return spatial;
        }
        throw new IllegalArgumentException("Unknown object in this scene. Read get_scene_tree again.");
    }

    private Map<String, Object> tree(Spatial spatial) {
        var result=summary(spatial);
        if (spatial instanceof Node n) result.put("children", n.getChildren().stream().map(this::tree).toList());
        return result;
    }

    private static int pageNumber(Map<String,Object> args,String key,int standard,int min,int max) {
        Object value=args.getOrDefault(key,standard);
        if(!(value instanceof Number n) || n.doubleValue()!=n.intValue() || n.intValue()<min || n.intValue()>max)
            throw new IllegalArgumentException("Invalid "+key);
        return n.intValue();
    }

    private Map<String,Object> summary(Spatial spatial) {
        var result = new LinkedHashMap<String, Object>();
        result.put("id", id(spatial));
        result.put("name", spatial.getName());
        result.put("type", spatial.getClass().getSimpleName());
        result.put("linkedContent",linkedContent(spatial));
        if (spatial instanceof AssetLinkNode link) result.put("linkedAssets",link.getAssetLoaderKeys().stream().map(k -> k.getName()).toList());
        var t = spatial.getLocalTranslation();
        var s = spatial.getLocalScale();
        result.put("translation", List.of(t.x, t.y, t.z));
        result.put("rotation", spatial.getLocalRotation().toAngles(null));
        result.put("scale", List.of(s.x, s.y, s.z));
        return result;
    }

    static String string(Map<String, Object> args, String key) {
        if (args.get(key) instanceof String s && !s.isBlank()) return s;
        throw new IllegalArgumentException("Expected a nonempty string for " + key);
    }

    static Vector3f vector(Object value) {
        if (!(value instanceof List<?> list) || list.size() != 3) throw new IllegalArgumentException("Expected [x,y,z]");
        float[] values = new float[3];
        for (int i = 0; i < 3; i++) {
            if (!(list.get(i) instanceof Number n) || !Float.isFinite(n.floatValue())) {
                throw new IllegalArgumentException("Transform components must be finite numbers");
            }
            values[i] = n.floatValue();
        }
        return new Vector3f(values[0], values[1], values[2]);
    }

    static void requireActive(SceneApplication app, SceneRequest request) {
        if (!request.isDisplayed() || app.getCurrentSceneRequest() != request) throw new IllegalStateException("Scene changed");
    }

    /**
     * jme3-core registers the scene history only as an {@code UndoRedo} service, so a lookup by its
     * concrete class finds nothing until something has asked for {@code UndoRedo} (e.g. Scene Composer).
     */
    static SceneUndoRedoManager sceneHistory() {
        for (var history : Lookup.getDefault().lookupAll(org.openide.awt.UndoRedo.class))
            if (history instanceof SceneUndoRedoManager manager) return manager;
        throw new IllegalStateException("Scene undo manager unavailable");
    }

    static <T> T onEdt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        if(EventQueue.isDispatchThread()) return action.call();
        EventQueue.invokeLater(task);
        return awaitCompletion(task);
    }

    static <T> T render(SceneApplication app, Callable<T> action) throws Exception {
        // A queued task that never started must not mutate the scene after a timeout.
        // Once started, wait for the real outcome before registering the undo record.
        var started = new CountDownLatch(1);
        var admitted = new java.util.concurrent.atomic.AtomicBoolean();
        var task = new FutureTask<>(action);
        app.enqueue(() -> {
            if (admitted.compareAndSet(false, true)) {
                started.countDown();
                task.run();
            }
        });
        try {
            if (!started.await(3, TimeUnit.SECONDS) && admitted.compareAndSet(false, true))
                throw new IllegalStateException("Renderer unavailable");
        } catch(InterruptedException disconnected) {
            if(admitted.compareAndSet(false,true)) throw disconnected;
            Thread.currentThread().interrupt();
        }
        return awaitCompletion(task);
    }

    // An admitted native edit may already own the undo record. Preserve its actual outcome on disconnect.
    private static <T> T awaitCompletion(FutureTask<T> task) throws ExecutionException {
        boolean interrupted=false;
        try {
            while(true) {
                try { return task.get(); }
                catch(InterruptedException lostClient){ interrupted=true; }
            }
        } finally { if(interrupted) Thread.currentThread().interrupt(); }
    }
}
