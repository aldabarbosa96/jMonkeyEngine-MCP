package com.jme3.gde.mcp;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.spec.McpSchema.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

final class ToolCatalog {
    interface Handler {
        Object call(String name, Map<String, Object> arguments) throws Exception;
    }

    private static final Map<String, Object> STRING = Map.of("type", "string", "minLength", 1);
    private static final Map<String, Object> VECTOR = Map.of("type", "array", "minItems", 3, "maxItems", 3,
            "items", Map.of("type", "number"));

    private final SceneRequests requests = new SceneRequests();
    private final List<Tool> exported;

    ToolCatalog() { this(null); }
    ToolCatalog(List<Tool> exported) { this.exported = exported; }

    // Build-time entry point. Listing tools over stdio must work before NetBeans starts.
    public static void main(String[] args) throws Exception {
        var tools = new java.util.ArrayList<Tool>();
        new ToolCatalog(tools).register(null, (name, arguments) -> null);
        tools.sort(java.util.Comparator.comparing(Tool::name));
        java.nio.file.Files.write(java.nio.file.Path.of(args[0]), McpJsonDefaults.getMapper().writeValueAsBytes(tools));
    }

    void register(McpServer.StatelessSyncSpecification server, Handler handler) {
        for(String name : List.of("get_scene_request","cancel_scene_request"))
            add(server,(operation,args)->requests.status(args,operation.equals("cancel_scene_request")),name,
                    "Inspect a tracked request or cancel publication while a processor or probe is preparing.",
                    Map.of("requestId",STRING),"requestId");
        add(server,handler,"list_scene_processors","Discover native SDK providers, module ownership, adapter schemas and selection context.",Map.of("id",STRING));
        add(server,handler,"process_scene","Plan, apply or cancel a native processing operation. Discover option schemas with list_scene_processors. Output paths are relative to the project assets.",
                Map.of("id",STRING,"operation",Map.of("enum",SceneProcessing.OPERATIONS),"phase",Map.of("enum",List.of("plan","apply","cancel")),
                        "options",Map.of("type","object")),"id","operation","phase");
        add(server, TerrainInspector::inspect, "get_active_terrain",
                "Read the active Terrain Editor terrain and its diffuse and normal texture layers.", Map.of());
        var slot=TerrainLayers.SLOT;
        var numeric=Map.of("type","number");
        add(server,TerrainLayers::call,"set_terrain_layer","Add or edit a TerrainLighting slot; normal:null clears the normal map. Alpha binds a missing project blend PNG.",
                Map.of("layer",slot,"diffuse",STRING,"normal",Map.of("type",List.of("string","null")),"scale",numeric,"alpha",STRING),"layer");
        for(String tool:List.of("select_terrain_layer","remove_terrain_layer"))
            add(server,TerrainLayers::call,tool,"Select a native texture row or remove its layer and clear its blend channel.",Map.of("layer",slot),"layer");
        add(server,TerrainLayers::call,"set_terrain_surface","Set terrain shininess and triplanar projection.",Map.of("shininess",numeric,"triplanar",Map.of("type","boolean")));
        add(server,TerrainLayers::call,"paint_terrain","Paint or erase one blend channel with ordered native brush stamps.",Map.of("layer",slot,"mode",Map.of("enum",List.of("paint","erase")),
                "points",Map.of("type","array","items",TerrainSculpt.POINT,"minItems",1,"maxItems",128),"strength",numeric,"radius",numeric),"layer","mode","points","radius","strength");
        add(server,TerrainLayers::call,"save_terrain","Save the active terrain document and its modified blend maps.",Map.of());
        add(server,TerrainSculpt::call,"sculpt_terrain","Apply ordered grid stamps as one native undoable terrain stroke. Level uses a raw height or reference point; slope uses reference and end.",
                TerrainSculpt.FIELDS,"brush","points","radius","strength");
        for (String tool : List.of("get_terrain_history","undo_terrain","redo_terrain"))
            add(server,TerrainSculpt::call,tool,"Inspect or navigate the active native Terrain Editor history.",Map.of());
        add(server,TerrainInspector::inspect,"sample_terrain_heights","Read raw vertex heights in [x,z] heightmap grid coordinates, in input order.",
                Map.of("points",Map.of("type","array","minItems",1,"maxItems",256,"items",Map.of("type","array","minItems",2,"maxItems",2,"items",Map.of("type","integer","minimum",0)))),"points");
        var creation=TerrainDocuments.fields("terrain");
        creation.put("asset",STRING);creation.put("project",STRING);creation.put("mode",Map.of("enum",List.of("flat","hills","heightmap")));
        add(server,handler,"create_terrain","Create a new project .j3o and its dedicated terrain textures, then activate the native editor.",creation,"asset","mode");
        add(server,handler,"close_terrain","Close the active terrain. Pending edits default to cancel. Save includes PNGs.",
                Map.of("onModified",Map.of("enum",List.of("cancel","save","discard"))));
        TerrainDocuments.OPERATIONS.forEach((tool,op)->add(server,TerrainDocuments::edit,tool,switch(tool) {
            case "rename_terrain" -> "Rename the saved terrain node and create new project blend maps, retaining the original files.";
            case "set_terrain_lod" -> "Configure the active native distance LOD control.";
            case "generate_terrain_entropy" -> "Compute per-patch geometric LOD errors for the active terrain.";
            default -> "Add a sky to the terrain scene from one project texture or six cube faces.";
        },TerrainDocuments.fields(op),op.equals("renameTerrain") ? new String[]{"name"} : new String[]{}));
        add(server,handler,"open_terrain","Open a project .j3o in the native Terrain Editor. Save pending changes first.",
                Map.of("project",STRING,"asset",STRING),"asset");
        add(server,MaterialRender::edit,"set_material_render_state","Edit additional render states together. PolyOffset is [factor, units].",MaterialRender.STATES);
        add(server,MaterialRender::preview,"get_material_preview","Read the active material preview controls.",Map.of());
        add(server,MaterialRender::preview,"set_material_preview","Select the preview model, PBR environment and continuous animation.",
                Map.of("shape",Map.of("enum",MaterialRender.SHAPES),"pbr",MaterialRender.FLAG,"animation",MaterialRender.FLAG));
        add(server,MaterialRender::preview,"capture_material_preview","Return the rendered native material thumbnail as PNG.",Map.of());
        var guard=Map.<String,Object>of("revision",STRING);
        for(String tool:List.of("get_material_source","get_material_history"))
            add(server,MaterialWorkflow::controls,tool,"Inspect the focused material buffer, revision and native history.",Map.of());
        for(String tool:List.of("undo_material","redo_material"))
            add(server,MaterialWorkflow::controls,tool,"Navigate native material history at the supplied revision.",guard,"revision");
        add(server,MaterialWorkflow::controls,"set_material_editor_options","Select the native editor tab and immediate-save mode.",
                Map.of("revision",STRING,"view",Map.of("enum",List.of("design","source")),"saveImmediate",MaterialRender.FLAG),"revision");
        add(server,MaterialWorkflow::edit,"replace_material_source","Validate and replace the active .j3m buffer as one undoable edit.",
                Map.of("revision",STRING,"text",STRING),"revision","text");
        add(server,MaterialWorkflow::edit,"material_batch","Apply ordered unique text replacements to one draft as one validated edit.",
                Map.of("revision",STRING,"edits",Map.of("type","array","minItems",1,"maxItems",128,"items",Map.of("type","object",
                        "properties",Map.of("find",STRING,"replace",Map.of("type","string")),"required",List.of("find","replace"),"additionalProperties",false))),"revision","edits");
        add(server,MaterialTextureAsset::store,"store_material_texture","Create a new project PNG in an existing folder from base64 image data.",
                Map.of("revision",STRING,"asset",STRING,"png",STRING),"revision","asset","png");
        var materials=new MaterialDocuments();
        add(server,materials::call,"list_material_documents","List project material assets, definitions and open Material Editor tabs.",Map.of());
        add(server,materials::call,"open_material","Activate a project .j3m, preserving other tabs and drafts.",Map.of("project",STRING,"asset",STRING),"asset");
        add(server,materials::call,"create_material","Create a new project .j3m and open it.",Map.of("project",STRING,"asset",STRING,"definition",STRING,"name",STRING),"asset","definition");
        add(server,materials::call,"save_material","Save the active material with its native save action. Optional revision guards concurrent edits.",guard);
        add(server,materials::call,"save_material_as","Save a new copy of the active buffer in the same project and activate it. Keep the original open.",Map.of("asset",STRING,"revision",STRING),"asset");
        add(server,materials::call,"close_material","Close the active material. Defaults to cancel when modified.",Map.of("onModified",Map.of("enum",List.of("cancel","save","discard")),"revision",STRING));
        add(server,MaterialInspector::editDocument,"rename_material","Change the material header name.",Map.of("name",STRING),"name");
        add(server,MaterialInspector::editDocument,"change_material_definition","Switch .j3md and keep compatible overrides. Incompatible values require explicit drop.",Map.of("definition",STRING,"onIncompatible",Map.of("enum",List.of("cancel","drop"))),"definition");
        add(server,MaterialInspector::editDocument,"reset_material_parameter","Remove the explicit parameter and restore the definition default.",Map.of("parameter",STRING),"parameter");
        add(server,(name,args)->MaterialMaps.list(),"list_material_textures","List texture assets indexed in the active material project.",Map.of());
        var wrapMode=Map.of("enum",java.util.Arrays.stream(com.jme3.texture.Texture.WrapMode.values()).map(Enum::name).toList());
        add(server,MaterialInspector::setMapOrVector,"set_material_texture","Assign a project texture and its complete sampler settings. Omitted options use loader defaults. Remove with reset_material_parameter.",
                Map.of("parameter",STRING,"asset",STRING,"flipY",Map.of("type","boolean"),"repeat",Map.of("type","boolean"),
                        "wrap",Map.of("type","object","properties",Map.of("S",wrapMode,"T",wrapMode,"R",wrapMode),"additionalProperties",false),
                        "minFilter",Map.of("enum",java.util.Arrays.stream(com.jme3.texture.Texture.MinFilter.values()).map(Enum::name).toList()),
                        "magFilter",Map.of("enum",java.util.Arrays.stream(com.jme3.texture.Texture.MagFilter.values()).map(Enum::name).toList())),"parameter","asset");
        add(server,MaterialInspector::setMapOrVector,"set_material_vector","Set a Vector2, Vector3 or Vector4 declared by the material definition.",
                Map.of("parameter",STRING,"value",Map.of("type","array","minItems",2,"maxItems",4,"items",Map.of("type","number"))),"parameter","value");
        add(server, (name, args) -> MaterialInspector.inspect(), "get_active_material",
                "Inspect the focused Material Editor document, its definition and material parameters.", Map.of());
        add(server, (name, args) -> MaterialInspector.setScalar(args), "set_material_scalar",
                "Set a declared Boolean, Float or Int in the focused .j3m using its native save mode and undo history.",
                Map.of("parameter", STRING, "value", Map.of("oneOf", List.of(Map.of("type","boolean"), Map.of("type","number")))), "parameter", "value");
        add(server, (name, args) -> MaterialInspector.setColor(args), "set_material_color",
                "Set a declared Color parameter on the focused material, honoring the editor's save mode.",
                Map.of("parameter", STRING, "rgba", Map.of("type", "array", "minItems", 4, "maxItems", 4,
                        "items", Map.of("type", "number", "minimum", 0, "maximum", 1))), "parameter", "rgba");
        add(server, handler, "get_viewport", "Read the native Scene Composer camera, orbit focus, cursor and editing controls.", Map.of());
        var toggle = Map.of("type","boolean");
        add(server, handler, "set_viewport_options", "Update the viewport toolbar and gizmo settings.", Map.of(
                "grid",toggle,"selectionOutline",toggle,"snapGrid",toggle,"snapScene",toggle,"pickGeometry",toggle,"pickTerrain",toggle,
                "tool",Map.of("enum",List.of("select","move","rotate","scale")),
                "space",Map.of("enum",List.of("local","global","camera"))));
        add(server, handler, "set_scene_cursor", "Set the world-space 3D cursor by position or snap to the current selection.",
                Map.of("position",VECTOR,"toSelection",toggle));
        add(server, handler, "set_viewport_camera", "Set the editor camera pose, projection or perspective lens. lookAt sets the orbit focus.",
                Map.of("view",Map.of("enum",List.of("front","back","left","right","top","bottom")),
                        "position",VECTOR,"lookAt",VECTOR,"projection",Map.of("enum",List.of("perspective","orthographic")),
                        "fov",Map.of("type","integer","minimum",1,"maximum",179),
                        "near",Map.of("type","number"),"far",Map.of("type","number")));
        add(server,handler,"add_audio_node","Attach a buffered project WAV or OGG to a native AudioNode.",
                Map.of("name",STRING,"parent",STRING,"asset",STRING),"name","asset");
        var number = Map.of("type","number");
        var audioFields = new java.util.LinkedHashMap<String,Object>();
        audioFields.put("id",STRING);
        for (String key : List.of("volume","pitch","refDistance","maxDistance","innerAngle","outerAngle","timeOffset")) audioFields.put(key,number);
        for (String key : List.of("looping","positional","directional","reverbEnabled","velocityFromTranslation")) audioFields.put(key,toggle);
        for (String key : List.of("direction","velocity")) audioFields.put(key,VECTOR);
        for (String key : List.of("dryFilter","reverbFilter")) audioFields.put(key,Map.of("type",List.of("object","null"),
                "properties",Map.of("volume",number,"highFreqVolume",number),"required",List.of("volume","highFreqVolume"),"additionalProperties",false));
        add(server,handler,"update_audio_node","Edit native sound settings, cone angles in degrees, offset in seconds and low-pass filters.",audioFields,"id");
        add(server,handler,"replace_audio_clip","Replace buffered project WAV/OGG on the same node. Stops playback and resets the offset.",
                Map.of("id",STRING,"asset",STRING),"id","asset");
        add(server,handler,"preview_audio","Play, pause or stop audio in the active scene.",
                Map.of("id",STRING,"action",Map.of("enum",List.of("play","pause","stop"))),"id","action");
        add(server,handler,"add_particle_emitter","Attach a native triangle particle emitter.",
                Map.of("name",STRING,"parent",STRING),"name");
        var emitterFields = new java.util.LinkedHashMap<String,Object>();
        emitterFields.put("id",STRING);
        emitterFields.put("enabled",toggle);
        emitterFields.put("capacity",Map.of("type","integer","minimum",1,"maximum",100000));
        for (String field : List.of("lowLife","highLife","startSize","endSize")) emitterFields.put(field,number);
        emitterFields.put("rate",Map.of("type","number","minimum",0,"maximum",100000));
        emitterFields.put("gravity",VECTOR);
        for (String key : List.of("worldSpace","randomAngle","randomImage","facingVelocity")) emitterFields.put(key,toggle);
        emitterFields.put("rotateSpeed",number);
        emitterFields.put("faceNormal",Map.of("type",List.of("array","null"),"items",number,"minItems",3,"maxItems",3));
        for (String key : List.of("imagesX","imagesY")) emitterFields.put(key,Map.of("type","integer","minimum",1,"maximum",1024));
        emitterFields.put("meshType",Map.of("enum",List.of("Point","Triangle")));
        emitterFields.put("shape",Map.of("type","object","description","point(point), sphere(center,radius), box(min,max), meshVertex/meshFace/meshConvex(geometryId). Supply type and listed fields."));
        emitterFields.put("influencer",Map.of("type","object","description","default, radial, newtonian or empty. Supply type and desired velocity, variation, origin, radialVelocity, horizontal, normalVelocity, surfaceTangentFactor or surfaceTangentRotation."));
        var rgba = Map.of("type","array","minItems",4,"maxItems",4,"items", Map.of("type","number","minimum",0,"maximum",1));
        emitterFields.put("startColor",rgba);
        emitterFields.put("endColor",rgba);
        add(server,handler,"update_particle_emitter","Edit emitter settings. Lifetimes are seconds and rate is particles per second.",
                emitterFields,"id");
        add(server,handler,"preview_particles","Emit a full burst or clear live particles.",
                Map.of("id",STRING,"action",Map.of("enum",List.of("emit","clear"))),"id","action");
        add(server,handler,"animation_track_visibility","Read or set the native Scene Explorer filters for legacy tracks.",
                Map.of("id",STRING,"bone",toggle,"audio",toggle,"effect",toggle),"id");
        var animationFields = new java.util.LinkedHashMap<String,Object>();
        for (String key : List.of("id","layer","clip","name","joint","target")) animationFields.put(key,STRING);
        var system=Map.of("enum",List.of("modern","legacy"));
        animationFields.put("system",system);
        animationFields.put("action",Map.of("enum",List.of("layer","removeLayer","attachJoint","renameClip","removeClip",
                "extract","addAudioTrack","addEffectTrack","updateTrack","removeTrack")));
        animationFields.put("joints",Map.of("type","array","items",STRING));
        for (String key : List.of("startFrame","endFrame","track")) animationFields.put(key,Map.of("type","integer","minimum",0));
        animationFields.put("offset",number);
        add(server,handler,"edit_animation","Edit native clips, layers, masks, anchors or legacy tracks. Clip rename/removal requires system. Frame bounds are inclusive, track indices start at zero and offsets are seconds.",animationFields,"id","action");
        add(server,handler,"preview_animation","Play, seek or stop a modern layer or legacy channel. Time is in seconds.",
                Map.of("id",STRING,"system",system,"action",Map.of("enum",List.of("play","seek","stop")),"layer",STRING,"clip",STRING,
                        "channel",Map.of("type","integer","minimum",0),"time",number,"speed",number,"loop",toggle,
                        "loopMode",Map.of("enum",List.of("DontLoop","Loop","Cycle"))),"id","action","system");
        var controlFields = new java.util.LinkedHashMap<String,Object>();
        controlFields.put("id",STRING);
        for (String field : List.of("mass","radius","height","stepHeight","jumpSpeed","fallSpeed","maxSlope",
                "friction","restitution","linearDamping","angularDamping","speed","frictionSlip","suspensionStiffness",
                "suspensionCompression","suspensionDamping","maxSuspensionTravelCm","maxSuspensionForce"))
            controlFields.put(field,Map.of("type","number"));
        controlFields.put("gravity",VECTOR);
        controlFields.put("protectGravity",Map.of("type","boolean"));
        controlFields.put("collisionGroup",Map.of("type","integer"));
        controlFields.put("collideWithGroups",Map.of("type","integer"));
        controlFields.put("enabled",Map.of("type","boolean"));
        controlFields.put("kinematic",Map.of("type","boolean"));
        controlFields.put("waypoints",Map.of("type","array","minItems",2,"items",VECTOR));
        var newControl = new java.util.LinkedHashMap<>(controlFields);
        newControl.put("halfExtents",VECTOR);
        newControl.put("className",STRING);
        newControl.put("type",Map.of("enum",List.of("rigidBody","character","motionPath","ghost","vehicle","project")));
        add(server,handler,"add_scene_control","Attach a physics control, motion path or compiled project Control (className).",newControl,"id","type");
        controlFields.remove("radius");
        controlFields.remove("height");
        controlFields.put("boxHalfExtents",VECTOR);
        controlFields.put("collisionShape",Map.of("type","object","required",List.of("type"),"additionalProperties",false,
                "properties",Map.of("type",Map.of("enum",List.of("box","sphere","capsule","cone","cylinder","hull","mesh")),
                        "halfExtents",VECTOR,"radius",Map.of("type","number","exclusiveMinimum",0),
                        "height",Map.of("type","number","exclusiveMinimum",0),"axis",Map.of("enum",List.of("x","y","z")))));
        controlFields.put("controlId",STRING);
        add(server,handler,"update_scene_control","Edit typed settings on an attached control.",controlFields,"id","controlId");
        add(server,handler,"remove_scene_control","Detach a supported control; undo restores its order.",
                Map.of("id",STRING,"controlId",STRING),"id","controlId");
        var index=Map.of("type","integer","minimum",0);
        var wheel=new java.util.LinkedHashMap<String,Object>(Map.of("id",STRING,"controlId",STRING,"index",index,
                "action",Map.of("enum",List.of("add","update","remove")),"location",VECTOR,"axle",VECTOR,"direction",VECTOR,"front",Map.of("type","boolean")));
        VehicleWheels.SETTINGS.keySet().forEach(key -> wheel.put(key,Map.of("type","number","minimum",0)));
        add(server,handler,"edit_vehicle_wheel","Add a wheel at a local location, update native wheel settings, or remove by index. Stop physics first.",
                wheel,"id","controlId","action");
        add(server,handler,"reorder_scene_control","Move a supported control to its final zero-based index.",
                Map.of("id",STRING,"controlId",STRING,"index",index),"id","controlId","index");
        add(server,handler,"get_physics_preview","Read the native Scene Composer physics simulation status.",Map.of());
        add(server,handler,"set_project_property","Edit a scalar, enum or math value. Use dotted paths for nested bean properties.",
                Map.of("id",STRING,"controlId",STRING,"key",STRING,"property",STRING,"value",Map.of("type",List.of("string","number","boolean","array","object","null"))),"id","property","value");
        add(server,handler,"preview_controls","Start or stop previewable controls on an object and its descendants.",
                Map.of("id",STRING,"enabled",Map.of("type","boolean")),"id","enabled");
        add(server,handler,"preview_motion_path","Play or stop a motion event, or show/hide its native debug shapes.",
                Map.of("id",STRING,"controlId",STRING,"action",Map.of("enum",List.of("play","stop","show","hide"))),"id","controlId","action");
        add(server,handler,"set_physics_preview","Start or stop the native simulation. Stopping leaves objects at their simulated positions.",
                Map.of("enabled",Map.of("type","boolean")),"enabled");
        add(server, handler, "set_render_properties", "Set local render properties. lodLevel selects an existing mesh LOD for this session.",
                Map.of("id",STRING,"cullHint",Map.of("enum",List.of("Inherit","Dynamic","Always","Never")),
                        "meshMode",Map.of("enum",List.of("Points","Lines","LineStrip","LineLoop","Triangles","TriangleStrip","TriangleFan")),
                        "shadowMode",Map.of("enum",List.of("Inherit","Off","Cast","Receive","CastAndReceive")),
                        "queueBucket",Map.of("enum",List.of("Inherit","Opaque","Transparent","Sky","Translucent","Gui")),
                        "lodLevel",Map.of("type","integer","minimum",0)), "id");
        add(server,handler,"get_property_sheet","List native Scene Explorer property sets, types, enum choices and editor writability. Follow children by zero-based path.",
                Map.of("id",STRING,"path",Map.of("type","array","items",index)),"id");
        add(server,handler,"set_bitmap_text","Edit BitmapText content and linear RGBA color.",Map.of("id",STRING,
                "text",Map.of("type","string"),"color",Map.of("type","array","minItems",4,"maxItems",4,"items",Map.of("type","number","minimum",0,"maximum",1))),"id");
        add(server,handler,"embed_material","Copy the assigned material into this geometry, preserving other instances.",Map.of("id",STRING),"id");
        add(server, handler, "assign_material", "Assign an existing project .j3m to a geometry.",
                Map.of("id",STRING,"asset",STRING),"id","asset");
        add(server,handler,"replace_model_link","Reload or repoint a single-model link from a project .j3o, preserving the link object.",Map.of("id",STRING,"asset",STRING),"id","asset");
        add(server,handler,"get_scene_dependencies","List current model/material references and dependencies recorded when the native asset document loaded.",Map.of());
        add(server, handler, "link_model", "Attach a project .j3o as an external AssetLinkNode under parent (default: root).",
                Map.of("asset",STRING,"parent",STRING),"asset");
        add(server, handler, "bake_light_probe", "Capture the active scene and attach the reflection probe to this object. Omit lightId to create one; supply lightId to rebake.",
                Map.of("id",STRING,"lightId",STRING,"name",STRING,"position",VECTOR,"radius",Map.of("type","number"),
                        "quality",Map.of("enum",List.of("fast","high"))),"id");
        add(server, handler, "get_object_properties", "Read the name, typed user data and directly attached lights.",
                Map.of("id", STRING,"property",STRING,"controlId",STRING,"key",STRING), "id");
        add(server, handler, "rename_object", "Set the display name of an editable object.",
                Map.of("id", STRING, "name", STRING), "id", "name");
        var metadataTypes=new java.util.ArrayList<>(List.of("String","Int","Float","Boolean","Long","Savable"));
        metadataTypes.addAll(PropertyValues.MATH.keySet().stream().sorted().toList());
        add(server, handler, "set_user_data", "Set a scalar from text, a math value, or a compiled project Savable by class name.",
                Map.of("id", STRING, "key", STRING, "type", Map.of("enum",metadataTypes),
                        "value", Map.of("type",List.of("string","array","object"))), "id","key","type","value");
        add(server, handler, "remove_user_data", "Remove a user-data entry. Undo restores its original typed value.",
                Map.of("id", STRING, "key", STRING), "id","key");
        var lightFields = new java.util.LinkedHashMap<String,Object>();
        lightFields.put("id", STRING);
        lightFields.put("name", STRING);
        lightFields.put("color", VECTOR);
        lightFields.put("direction", VECTOR);
        lightFields.put("position", VECTOR);
        lightFields.put("radius", Map.of("type","number","minimum",0));
        lightFields.put("range", Map.of("type","number","minimum",0));
        lightFields.put("innerAngle", Map.of("type","number","minimum",0));
        lightFields.put("outerAngle", Map.of("type","number","minimum",0));
        lightFields.put("enabled", Map.of("type","boolean"));
        var createFields = new java.util.LinkedHashMap<>(lightFields);
        createFields.put("type", Map.of("enum", List.of("ambient","directional","point","spot")));
        add(server, handler, "add_light", "Attach a light. Color is linear RGB. Position and direction are world-space.",
                createFields, "id","type","name");
        lightFields.put("lightId", STRING);
        lightFields.put("areaType",Map.of("enum",List.of("Spherical","OrientedBox")));
        lightFields.put("extents",VECTOR);
        add(server, handler, "update_light", "Edit properties of an attached light in place.", lightFields, "id","lightId");
        add(server, handler, "remove_light", "Detach an attached light.", Map.of("id",STRING,"lightId",STRING), "id","lightId");
        add(server, handler, "get_selection", "Read the selected scene objects from Scene Explorer.", Map.of());
        add(server, handler, "select_object", "Select an object, or its attached light and native gizmo where available.",
                Map.of("id", STRING,"lightId",STRING), "id");
        add(server, handler, "create_node", "Create an empty grouping node under parent (default: scene root).",
                Map.of("name", STRING, "parent", STRING), "name");
        add(server, handler, "duplicate_object", "Clone a subtree under its parent with the native (+1,0,+1) local offset.",
                Map.of("id", STRING), "id");
        add(server, handler, "reparent_object", "Move a subtree, preserving local transforms. Index is its final sibling position (default: last).",
                Map.of("id", STRING, "parent", STRING, "index", Map.of("type", "integer", "minimum", 0)), "id", "parent");
        add(server, handler, "get_scene_tree", "Read the hierarchy. With limit, page immediate children of parent (default root) using offset. Re-read after hierarchy edits.",
                Map.of("parent",STRING,"offset",Map.of("type","integer","minimum",0),"limit",Map.of("type","integer","minimum",1,"maximum",256)));
        add(server, handler, "list_assets", "List project assets by relative path. Defaults to the active scene project.", Map.of("project",STRING));
        var primitive = new java.util.LinkedHashMap<String,Object>();
        primitive.put("shape",Map.of("enum",PrimitiveFactory.SHAPES));
        primitive.put("name",STRING);
        primitive.put("parent",STRING);
        for (String key:List.of("radius","height","width")) primitive.put(key,number);
        for (String key:List.of("zSamples","radialSamples")) primitive.put(key,Map.of("type","integer","maximum",256));
        for (String key:List.of("extents","start","end")) primitive.put(key,VECTOR);
        for (String key:List.of("randomColor","interior","evenSlices","centered","flipCoords","closed","inverted")) primitive.put(key,toggle);
        primitive.put("color",rgba);
        primitive.put("materialDefinition",Map.of("enum",List.of("Common/MatDefs/Misc/Unshaded.j3md",
                "Common/MatDefs/Light/Lighting.j3md","Common/MatDefs/Light/PBRLighting.j3md")));
        add(server,handler,"create_primitive","Create a native shape under parent. Box extents are half sizes.",primitive,"shape","name");
        var ids=Map.of("type","array","items",STRING);
        var policy=Map.of("enum",List.of("save","discard","cancel"));
        add(server,handler,"list_scene_documents","List project asset folders, scenes and active document state.",Map.of());
        for (String tool:List.of("open_scene","create_scene"))
            add(server,handler,tool,"Open or create the project .j3o. Dirty documents default to cancel.",
                    Map.of("project",STRING,"asset",STRING,"onModified",policy),"asset");
        add(server,handler,"save_scene_as","Save and activate a new .j3o in the same project.",Map.of("asset",STRING),"asset");
        add(server,handler,"close_scene","Close the active document; choose the dirty document policy.",Map.of("onModified",policy));
        for (String tool:List.of("get_scene_history","undo_scene","redo_scene"))
            add(server,handler,tool,"Use the native active document history. Optional root guards against document changes.",Map.of("root",STRING));
        add(server,handler,"set_scene_selection","Update native explorer and viewer selection.",
                Map.of("mode",Map.of("enum",List.of("replace","add","remove","clear")),"ids",ids));
        add(server,handler,"scene_batch","Act on top-level selected subtrees. Cut/copy/paste share an MCP scene clipboard.",
                Map.of("action",Map.of("enum",List.of("copy","cut","paste","move","delete","duplicate")),
                        "ids",ids,"parent",STRING,"index",Map.of("type","integer","minimum",0)),"action");
        add(server,handler,"transform_objects","Apply a constrained delta atomically to the listed objects. Rotation is radians, scale is multiplicative. Preview validates without committing.",
                Map.of("ids",ids,"operation",Map.of("enum",List.of("translate","rotate","scale","toCursor")),
                        "delta",VECTOR,"space",Map.of("enum",List.of("local","global","camera")),
                        "axes",Map.of("enum",List.of("x","y","z","xy","xz","yz","xyz")),"preview",toggle),"ids","operation");
        add(server,handler,"pick_scene_object","Pick nearest geometry at viewport pixels measured from the top left.",
                Map.of("x",number,"y",number),"x","y");
        add(server,handler,"frame_object","Frame object bounds in the active camera.",Map.of("id",STRING),"id");
        add(server,handler,"navigate_viewport","Pan by camera-space delta, orbit by [yaw,pitch,0] radians, zoom by factor or focus the cursor.",
                Map.of("motion",Map.of("enum",List.of("pan","orbit","zoom","focusCursor")),"delta",VECTOR,"factor",number),"motion");
        add(server,handler,"get_viewer_display","Read native Scene Viewer toolbar toggles.",Map.of());
        add(server,handler,"set_viewer_display","Set native Scene Viewer toolbar toggles.",
                Map.of("cameraLight",toggle,"wireframe",toggle,"normals",toggle,"stats",toggle,"pbrSky",toggle,"filters",toggle));
        add(server, handler, "add_model", "Append a project .j3o model to the scene root.", Map.of("asset", STRING), "asset");
        add(server, handler, "transform_object", "Set absolute local transforms. Rotation uses jME fromAngles in radians.",
                Map.of("id", STRING, "translation", VECTOR, "rotation", VECTOR, "scale", VECTOR), "id");
        add(server, handler, "delete_object", "Detach an object from the active scene.", Map.of("id", STRING), "id");
        add(server, handler, "take_screenshot", "Capture the next rendered editor viewport frame as PNG.", Map.of());
        add(server, handler, "save_scene", "Save the active .j3o scene using the editor's asset writer.", Map.of());
    }

    private void add(McpServer.StatelessSyncSpecification server, Handler handler, String name,
            String description, Map<String, Object> properties, String... required) {
        boolean tracked=!name.startsWith("get_") && !name.startsWith("list_") &&
                !List.of("take_screenshot","cancel_scene_request","pick_scene_object").contains(name);
        var fields=new java.util.LinkedHashMap<>(properties);
        if(tracked) {
            fields.put("requestId",Map.of("type","string","format","uuid","description","Retry key, used together with expiresAt"));
            fields.put("expiresAt",Map.of("type","integer","description","Unix milliseconds, at most ten minutes ahead"));
        }
        boolean opensDocument = List.of("open_scene", "open_material", "open_terrain").contains(name);
        var schema = new java.util.LinkedHashMap<String,Object>();
        schema.put("type", "object");
        schema.put("properties", fields);
        schema.put("additionalProperties", false);
        if (opensDocument) {
            fields.put("path", Map.of("type","string","description","Absolute path; opens the owning SDK project automatically."));
            // Some MCP hosts require a plain object schema at the top level.
            description += " Supply either an absolute path, or asset with optional project.";
        } else schema.put("required", List.of(required));
        var tool = Tool.builder(name, schema).description(description).build();
        if (exported != null) { exported.add(tool); return; }
        server.toolCall(tool, (exchange, request) -> {
            var result = CallToolResult.builder();
            try {
                var args = request.arguments() == null ? Map.<String, Object>of() : request.arguments();
                if (!fields.keySet().containsAll(args.keySet()) || !(opensDocument && args.containsKey("path")) && !args.keySet().containsAll(List.of(required))) {
                    throw new IllegalArgumentException("Unexpected or missing argument for " + name);
                }
                if(tracked && (args.containsKey("requestId") || args.containsKey("expiresAt"))) {
                    var businessArgs=new java.util.LinkedHashMap<>(args);
                    businessArgs.remove("requestId");
                    businessArgs.remove("expiresAt");
                    return requests.execute(name,args,()->invoke(handler,name,businessArgs));
                }
                return invoke(handler,name,args);
            } catch (Exception ex) {
                return result.isError(true).addTextContent(errorText(ex)).build();
            }
        });
    }

    private static CallToolResult invoke(Handler handler,String name,Map<String,Object> args) {
        var result=CallToolResult.builder();
        try {
            Object value=handler.call(name, args.containsKey("path") && List.of("open_scene","open_material","open_terrain").contains(name)
                    ? ProjectDocuments.resolve(name,args) : args);
            if(value instanceof ImageContent image) return result.addContent(image).build();
            if (name.equals("open_scene") && args.containsKey("path"))
                result.structuredContent(Map.of("path", java.nio.file.Path.of((String)args.get("path")).toRealPath().toString(),
                        "sdkPid", ProcessHandle.current().pid()));
            return result.addTextContent(McpJsonDefaults.getMapper().writeValueAsString(value)).build();
        } catch(Exception failure) {
            return result.isError(true).addTextContent(errorText(failure)).build();
        }
    }

    /** NIO file exceptions carry only the path as their message, which reads as a bare path to clients. */
    static String errorText(Throwable failure) {
        Throwable cause=failure;
        while((cause instanceof ExecutionException || cause instanceof java.io.UncheckedIOException) && cause.getCause()!=null)
            cause=cause.getCause();
        if(cause instanceof java.nio.file.FileAlreadyExistsException e) return "Asset already exists: "+e.getFile();
        if(cause instanceof java.nio.file.NoSuchFileException e) return "Asset not found: "+e.getFile();
        return java.util.Objects.toString(cause.getMessage(),cause.getClass().getSimpleName());
    }
}
