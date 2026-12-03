package com.jme3.gde.mcp;

import com.jme3.gde.core.sceneexplorer.nodes.actions.*;
import java.util.*;
import org.openide.util.Lookup;
import org.openide.modules.Modules;

final class ProcessorRegistry {
    private static final String CORE="com.jme3.gde.core.sceneexplorer.nodes.actions.impl.";
    static final Map<String,String> providers=new LinkedHashMap<>();
    static final Map<String,Map<String,String>> options=new LinkedHashMap<>();
    static {
        register("tangents",CORE+"GenerateTangentsTool","");
        register("lod",CORE+"GenerateLODTool","method:PROPORTIONAL|CONSTANT values:number[]");
        register("optimize",CORE+"OptimizeGeometry","");
        register("atlas",CORE+"AtlasBatchGeometry","size:integer destination:assetPrefix");
        register("terrain","com.jme3.gde.terraineditor.AddTerrainAction","name:string size:integer patchSize:integer alphaSize:integer texture:asset destination:assetPrefix heightMap:asset smooth:number heightScale:number hills:integer seed:integer minRadius:number maxRadius:number flattening:number");
        register("sky","com.jme3.gde.terraineditor.sky.AddSkyboxAction","name:string texture:asset mode:SphereMap|CubeMap|EquirectMap flipY:boolean normalScale:vector3 west:asset east:asset north:asset south:asset top:asset bottom:asset");
        register("navigation","com.jme3.gde.nmgen.wizard.NewNavMeshWizardAction","name:string cellSize:number cellHeight:number minTraversableHeight:number maxTraversableStep:number maxTraversableSlope:number clipLedges:boolean traversableAreaBorderSize:number smoothingThreshold:integer useConservativeExpansion:boolean minUnconnectedRegionSize:integer mergeRegionSize:integer maxEdgeLength:number edgeMaxDeviation:number maxVertsPerPoly:integer contourSampleDistance:number contourMaxDeviation:number");
        register("renameTerrain","com.jme3.gde.terraineditor.RenameTerrainAction","name:string destination:assetPrefix");
        register("entropy","com.jme3.gde.terraineditor.tools.GenerateTerrainEntropiesAction","");
        register("terrainProperties",null,"quadrant:integer enabled:boolean multiplier:number");
    }

    private static void register(String op,String provider,String fields) {
        if(provider!=null) providers.put(op,provider);
        var schema=new LinkedHashMap<String,String>();
        if(!fields.isEmpty()) for(String f:fields.split(" ")) { var pair=f.split(":"); schema.put(pair[0],pair[1]); }
        options.put(op,schema);
    }

    static Map<String,Object> loaded() {
        var result=new TreeMap<String,Object>();
        for(var type:List.of(NewGeometryAction.class,NewSpatialAction.class,NewControlAction.class,ToolAction.class))
            for(var provider:Lookup.getDefault().lookupAll(type)) result.put(provider.getClass().getName(),provider);
        return result;
    }

    static List<Object> cameraShortcuts() {
        var rows=new ArrayList<>();
        var folder=org.openide.filesystems.FileUtil.getConfigFile("Shortcuts");
        if(folder!=null) for(var shortcut:folder.getChildren()) {
            var target=shortcut.getAttribute("originalFile");
            if(target instanceof String path && path.contains("com-jme3-gde-core-sceneviewer-actions-")) {
                rows.add(Map.of("key",shortcut.getName(),"action",path,"tool","set_viewport_camera",
                        "module","com.jme3.gde.core","requiresEditableScene",false,"test","testViewport"));
            }
        }
        return rows;
    }

    static List<Object> toolbar(javax.swing.JComponent panel,boolean viewer) {
        var rows=new ArrayList<>();
        var queue=new ArrayDeque<java.awt.Component>();
        queue.add(panel);
        while(!queue.isEmpty()) {
            var component=queue.remove();
            if(component instanceof javax.swing.JComponent widget) {
                String tip=widget.getToolTipText();
                if(widget instanceof javax.swing.JSlider || widget instanceof javax.swing.JSpinner) {
                    rows.add(Map.of("control",widget.getClass().getSimpleName(),"tool","set_viewport_camera"));
                    continue;
                }
                if(widget instanceof javax.swing.AbstractButton || widget instanceof javax.swing.JComboBox) {
                    if(tip!=null && !tip.isBlank()) {
                        String tool=viewer ? "set_viewer_display" : switch(tip) {
                            case "Move selected item to cursor" -> "transform_objects";
                            case "Snap cursor to zero","Snap cursor to selection center" -> "set_scene_cursor";
                            case "Set camera center to cursor center" -> "navigate_viewport";
                            case "Makes the Spatial physics enabled and generates a CollisionShape" -> "add_scene_control";
                            case "Emit all particles of all particle emitters from the selected Node" -> "preview_particles";
                            case "Start physics simulation","Stop the physics simulation and remove all objects from the physics space" -> "set_physics_preview";
                            case "Select","Move","Rotate","Scale","Snap to Scene","Snap to Grid","Select Geometries","Select Terrain",
                                    "Choose the transformation type used by tools.","Display selection","Display grid" -> "set_viewport_options";
                            default -> "requiresAdapter";
                        };
                        rows.add(Map.of("label",tip,"tool",tool,"enabled",widget.isEnabled()));
                    }
                    continue;
                }
            }
            if(component instanceof java.awt.Container container) Collections.addAll(queue,container.getComponents());
        }
        return rows;
    }

    static Map<String,Object> contextAction(javax.swing.Action action) {
        String label=Objects.toString(action.getValue(javax.swing.Action.NAME),"");
        List<String> tools=switch(action.getClass().getSimpleName()) {
            case "NewSpatialPopup" -> List.of("create_primitive","process_scene");
            case "NewControlPopup" -> List.of("add_scene_control");
            case "NewLightPopup" -> List.of("add_light");
            case "ToolPopup" -> List.of("process_scene");
            case "ControlsPopup" -> List.of("preview_controls");
            case "MotionPathPopup" -> List.of("preview_motion_path");
            case "TrackVisibilityPopup" -> List.of("animation_track_visibility");
            case "RenameAction" -> List.of("rename_object");
            case "CopyAction","CutAction","PasteAction" -> List.of("scene_batch");
            case "DeleteAction" -> List.of("delete_object");
            default -> switch(label) {
                case "Add User Data" -> List.of("set_user_data");
                case "Create armature mask","Get attachment Node","Add Audio Track","Add Effect Track","Extract sub-animation" -> List.of("edit_animation");
                case "Playback parameters" -> List.of("preview_animation");
                default -> label.startsWith("Play") || label.startsWith("Stop") ? List.of("preview_animation") : List.of();
            };
        };
        return Map.of("class",action.getClass().getName(),"name",label,"enabled",action.isEnabled(),
                "tools",tools,"requiresAdapter",tools.isEmpty());
    }

    static List<Object> describe() {
        var rows=new ArrayList<>();
        loaded().forEach((name,instance)->{
            String adapter=providers.entrySet().stream().filter(e->name.equals(e.getValue())).map(Map.Entry::getKey).findFirst().orElse(null);
            var row=new LinkedHashMap<String,Object>();
            if("navigation".equals(adapter) && !(instance instanceof NavigationMeshBuilder)) {
                row.put("requiresAdapter",true);
                row.put("requiredInterface",NavigationMeshBuilder.class.getName());
            } else if(adapter!=null) {
                row.put("tool","process_scene");
                row.put("operation",adapter);
                row.put("options",options.get(adapter));
            } else if(name.startsWith(CORE) && Set.of("NewGeometryBoxAction","NewGeometryCylinderAction","NewGeometryLineAction","NewGeometryQuadAction",
                    "NewGeometrySphereAction","NewGeometryWireBoxAction","NewGeometryWireSphereAction").contains(instance.getClass().getSimpleName()))
                row.put("tool","create_primitive");
            else if(name.startsWith(CORE) && Set.of("NewCharacterAction","NewCustomControlWizardAction","NewMotionEventAction","NewRigidBodyAction").contains(instance.getClass().getSimpleName()))
                row.put("tool","add_scene_control");
            else row.put("requiresAdapter",true);
            var module=Modules.getDefault().ownerOf(instance.getClass());
            row.put("module",module==null?"unregistered":module.getCodeNameBase());
            row.put("provider",name);
            row.put("context",instance instanceof ToolAction t ? t.getNodeClass().getSimpleName() :
                    instance instanceof NewControlAction ? "Spatial" : "Node");
            row.put("requiresEditableScene",true);
            if(row.containsKey("tool")) {
                row.put("schemaTool",row.get("tool"));
                row.put("test",switch(row.get("tool").toString()) {
                    case "create_primitive" -> "ConstructionProbe";
                    case "add_scene_control" -> "testControls";
                    default -> "ProcessingProbe";
                });
            }
            rows.add(row);
        });
        return rows;
    }
}
