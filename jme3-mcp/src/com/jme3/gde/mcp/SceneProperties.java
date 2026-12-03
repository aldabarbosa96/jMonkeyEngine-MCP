package com.jme3.gde.mcp;

import com.jme3.light.*;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Vector3f;
import com.jme3.scene.Spatial;
import java.util.*;
import java.util.function.Consumer;

/** Scene Composer object properties. SceneTools executes these operations on the render thread. */
final class SceneProperties {
    static final Set<String> EDITS = Set.of("rename_object", "set_user_data", "remove_user_data",
            "add_light", "update_light", "remove_light", "set_render_properties", "embed_material","set_bitmap_text","set_project_property");
    private final Map<Light,String> ids = new WeakHashMap<>();

    LightProbe probe(Spatial owner, String key) {
        for (Light candidate : owner.getLocalLightList())
            if (candidate instanceof LightProbe p && key.equals(ids.get(candidate))) return p;
        throw new IllegalArgumentException("Unknown probe on this object");
    }

    String id(Light light) {
        return ids.computeIfAbsent(light, ignored -> UUID.randomUUID().toString());
    }

    Map<String,Object> inspect(com.jme3.gde.core.assets.ProjectAssetManager manager,String id, Spatial owner) {
        var result = new LinkedHashMap<String,Object>();
        result.put("id", id);
        result.put("name", owner.getName());
        result.put("class",owner.getClass().getName());
        result.put("vertices",owner.getVertexCount());
        result.put("triangles",owner.getTriangleCount());
        result.put("effectiveRender",Map.of("cullHint",owner.getCullHint().name(),
                "shadowMode",owner.getShadowMode().name(),"queueBucket",owner.getQueueBucket().name()));
        result.put("localTranslation",xyz(owner.getLocalTranslation()));
        result.put("localScale",xyz(owner.getLocalScale()));
        var q = owner.getLocalRotation();
        result.put("localRotation",List.of(q.getX(),q.getY(),q.getZ(),q.getW()));
        if (owner instanceof com.jme3.font.BitmapText text) {
            var c = text.getColor()==null ? ColorRGBA.White : text.getColor();
            result.put("bitmapText",Map.of("text",text.getText(),"color",List.of(c.r,c.g,c.b,c.a)));
        }
        result.put("cullHint", owner.getLocalCullHint().name());
        result.put("shadowMode", owner.getLocalShadowMode().name());
        result.put("queueBucket", owner.getLocalQueueBucket().name());
        var rotation = owner.getWorldRotation();
        result.put("worldTranslation",xyz(owner.getWorldTranslation()));
        result.put("worldRotation",List.of(rotation.getX(),rotation.getY(),rotation.getZ(),rotation.getW()));
        result.put("worldScale",xyz(owner.getWorldScale()));
        var bounds = owner.getWorldBound();
        if (bounds instanceof com.jme3.bounding.BoundingBox box)
            result.put("worldBound",Map.of("type","box","center",xyz(box.getCenter()),"extents",xyz(box.getExtent(null))));
        else if (bounds instanceof com.jme3.bounding.BoundingSphere sphere)
            result.put("worldBound",Map.of("type","sphere","center",xyz(sphere.getCenter()),"radius",sphere.getRadius()));
        if (owner instanceof com.jme3.scene.Geometry g) {
            var mesh = g.getMesh();
            if (mesh != null) result.put("mesh", Map.of("mode",mesh.getMode().name(),"vertices",mesh.getVertexCount(),
                    "triangles",mesh.getTriangleCount(),"lodLevels",mesh.getNumLodLevels(),"lodLevel",g.getLodLevel()));
            var mat = g.getMaterial();
            result.put("materialAsset", mat == null ? null : mat.getAssetName());
            result.put("materialDefinition", mat == null ? null : mat.getMaterialDef().getAssetName());
        }
        if (owner instanceof com.jme3.scene.AssetLinkNode link)
            result.put("linkedAssets", link.getAssetLoaderKeys().stream().map(k -> k.getName()).toList());
        var data = new TreeMap<String,Object>();
        for (String key : owner.getUserDataKeys()) {
            Object value = owner.getUserData(key);
            var entry = new LinkedHashMap<String,Object>();
            entry.put("type", type(value));
            entry.put("editable", scalar(value) || PropertyValues.MATH.containsValue(value.getClass()));
            if (scalar(value)) entry.put("value", value.toString());
            if (PropertyValues.MATH.containsValue(value.getClass())) entry.put("value",PropertyValues.encode(value));
            if (value instanceof com.jme3.export.Savable) {
                entry.put("class",value.getClass().getName());
                var fields=ProjectTypes.inspect(manager,value);
                entry.put("projectProperties",fields);
                if (!fields.isEmpty()) entry.put("editable",true);
            }
            data.put(key, entry);
        }
        result.put("userData", data);
        var lights = new ArrayList<Map<String,Object>>();
        for (Light light : owner.getLocalLightList()) {
            var fields = new LinkedHashMap<String,Object>();
            fields.put("lightId", id(light));
            fields.put("type", light.getType().name().toLowerCase(Locale.ROOT));
            fields.put("name", light.getName());
            fields.put("enabled", light.isEnabled());
            var c = light.getColor();
            fields.put("color", List.of(c.r,c.g,c.b));
            if (light instanceof LightProbe probe) {
                fields.put("ready",probe.isReady());
                fields.put("areaType",probe.getAreaType().name());
                if (probe.getArea() instanceof OrientedBoxProbeArea box) {
                    fields.put("extents",xyz(box.getExtent()));
                    var rot=box.getRotation();
                    fields.put("areaRotation",List.of(rot.getX(),rot.getY(),rot.getZ(),rot.getW()));
                }
                fields.put("hasPrefilteredMap",probe.getPrefilteredEnvMap() != null);
                fields.put("position",xyz(probe.getPosition()));
                fields.put("radius",probe.getArea().getRadius());
                fields.put("mipMaps",probe.getNbMipMaps());
            } else if (light instanceof PointLight p) {
                fields.put("position", xyz(p.getPosition()));
                fields.put("radius", p.getRadius());
            } else if (light instanceof SpotLight s) {
                fields.put("position", xyz(s.getPosition()));
                fields.put("direction", xyz(s.getDirection()));
                fields.put("range", s.getSpotRange());
                fields.put("innerAngle", s.getSpotInnerAngle());
                fields.put("outerAngle", s.getSpotOuterAngle());
            } else if (light instanceof DirectionalLight d) fields.put("direction", xyz(d.getDirection()));
            lights.add(fields);
        }
        result.put("lights", lights);
        return result;
    }

    private static List<Float> xyz(Vector3f v) { return List.of(v.x,v.y,v.z); }

    SceneTools.Change edit(com.jme3.gde.core.scene.SceneRequest scene,String tool, Map<String,Object> args, Spatial owner) {
        String ownerId = SceneTools.string(args,"id");
        var changes = new ArrayList<Update>();
        String resultId = ownerId;
        switch (tool) {
            case "embed_material" -> {
                if (!(owner instanceof com.jme3.scene.Geometry g) || g.getMaterial() == null ||
                        g.getMaterial().getKey() == null) throw new IllegalArgumentException("Select a geometry with an assigned material asset");
                var before = g.getMaterial();
                var copy = before.clone();
                copy.setKey(null);
                return new SceneTools.Change(ownerId,List.of(owner),() -> g.setMaterial(copy),
                        () -> g.setMaterial(before),true,before,copy);
            }
            case "set_bitmap_text" -> {
                if (!(owner instanceof com.jme3.font.BitmapText text)) throw new IllegalArgumentException("Select a BitmapText");
                if (args.containsKey("text")) {
                    if (!(args.get("text") instanceof String value)) throw new IllegalArgumentException("Expected text");
                    changes.add(update(text::setText,text.getText(),value));
                }
                if (args.containsKey("color")) {
                    if (!(args.get("color") instanceof List<?> values) || values.size()!=4)
                        throw new IllegalArgumentException("Expected four RGBA components");
                    float[] rgba = new float[4];
                    for (int i=0;i<4;i++) {
                        if (!(values.get(i) instanceof Number n) || !(n.doubleValue()>=0 && n.doubleValue()<=1))
                            throw new IllegalArgumentException("Expected RGBA components in [0,1]");
                        rgba[i]=n.floatValue();
                    }
                    var before=text.getColor()==null ? ColorRGBA.White : text.getColor();
                    changes.add(update(text::setColor,before.clone(),new ColorRGBA(rgba[0],rgba[1],rgba[2],rgba[3])));
                }
            }
            case "set_render_properties" -> {
                if (args.containsKey("meshMode")) {
                    if (!(owner instanceof com.jme3.scene.Geometry g) || g.getMesh()==null)
                        throw new IllegalArgumentException("Select a geometry with a mesh");
                    var mode=com.jme3.scene.Mesh.Mode.valueOf(SceneTools.string(args,"meshMode"));
                    if (mode==com.jme3.scene.Mesh.Mode.Hybrid || mode==com.jme3.scene.Mesh.Mode.Patch)
                        throw new IllegalArgumentException("This topology requires dedicated mesh data");
                    var local=g.getMesh().clone();
                    local.setMode(mode);
                    changes.add(update(g::setMesh,g.getMesh(),local));
                }
                if (args.containsKey("cullHint")) changes.add(update(owner::setCullHint,owner.getLocalCullHint(),
                        Spatial.CullHint.valueOf(SceneTools.string(args,"cullHint"))));
                if (args.containsKey("shadowMode")) changes.add(update(owner::setShadowMode,owner.getLocalShadowMode(),
                        com.jme3.renderer.queue.RenderQueue.ShadowMode.valueOf(SceneTools.string(args,"shadowMode"))));
                if (args.containsKey("queueBucket")) changes.add(update(owner::setQueueBucket,owner.getLocalQueueBucket(),
                        com.jme3.renderer.queue.RenderQueue.Bucket.valueOf(SceneTools.string(args,"queueBucket"))));
                if (args.containsKey("lodLevel")) {
                    if (!(owner instanceof com.jme3.scene.Geometry g) || g.getMesh() == null ||
                            !(args.get("lodLevel") instanceof Number n) || n.doubleValue() != n.intValue() ||
                            n.intValue() < 0 || n.intValue() >= g.getMesh().getNumLodLevels())
                        throw new IllegalArgumentException("Select an existing mesh LOD index");
                    changes.add(update(g::setLodLevel,g.getLodLevel(),n.intValue()));
                }
            }
            case "rename_object" -> changes.add(update(owner::setName, owner.getName(), SceneTools.string(args,"name")));
            case "set_user_data", "remove_user_data" -> {
                String key = SceneTools.string(args,"key");
                Object before = owner.getUserData(key);
                if (before == null && tool.equals("remove_user_data")) throw new IllegalArgumentException("Unknown user-data key");
                Object after = tool.equals("remove_user_data") ? null : "Savable".equals(args.get("type"))
                        ? ProjectTypes.create(scene.getManager(),SceneTools.string(args,"value"),com.jme3.export.Savable.class) : parse(args);
                changes.add(update(value -> owner.setUserData(key,value), before, after));
            }
            case "add_light" -> {
                Light l = switch (SceneTools.string(args,"type")) {
                    case "ambient" -> new AmbientLight();
                    case "point" -> new PointLight();
                    case "directional" -> new DirectionalLight(new Vector3f(-1,-1,-1).normalizeLocal());
                    case "spot" -> new SpotLight();
                    default -> throw new IllegalArgumentException("Unknown light type");
                };
                configure(l,args,changes);
                changes.add(new Update(() -> owner.addLight(l), () -> owner.removeLight(l)));
                resultId = id(l);
            }
            case "update_light", "remove_light" -> {
                String key = SceneTools.string(args,"lightId");
                Light light = null;
                for (Light candidate : owner.getLocalLightList()) if (key.equals(ids.get(candidate))) light = candidate;
                if (light == null) throw new IllegalArgumentException("Unknown light on this object");
                if (!(light instanceof AmbientLight || light instanceof DirectionalLight ||
                        light instanceof PointLight || light instanceof SpotLight || light instanceof LightProbe))
                    throw new IllegalArgumentException("Unsupported light type");
                final Light l = light;
                if (tool.equals("remove_light")) changes.add(new Update(() -> owner.removeLight(l), () -> owner.addLight(l)));
                else configure(l,args,changes);
                resultId = key;
            }
            default -> throw new IllegalArgumentException("Unknown property edit");
        }
        if (changes.isEmpty()) throw new IllegalArgumentException("Specify at least one editable property");
        return new SceneTools.Change(resultId, List.of(owner), () -> changes.forEach(c -> c.apply.run()),
                () -> changes.reversed().forEach(c -> c.revert.run()), true);
    }

    private record Update(Runnable apply, Runnable revert) {}
    private static <T> Update update(Consumer<T> setter, T before, T after) {
        return new Update(() -> setter.accept(after), () -> setter.accept(before));
    }

    private static void configure(Light l, Map<String,Object> args, List<Update> edits) {
        if (args.containsKey("areaType") || args.containsKey("extents")) {
            if (!(l instanceof LightProbe probe)) throw invalid(l,"areaType");
            if (args.containsKey("radius")) throw new IllegalArgumentException("Edit radius separately from area type");
            var before=probe.getAreaType();
            var after=LightProbe.AreaType.valueOf((String)args.getOrDefault("areaType",before.name()));
            float radius=probe.getArea().getRadius();
            var box=probe.getArea() instanceof OrientedBoxProbeArea b ? b : null;
            Vector3f oldExtent=box==null ? new Vector3f(radius,radius,radius) : box.getExtent().clone();
            var oldRotation=box==null ? new com.jme3.math.Quaternion() : box.getRotation().clone();
            var extent=args.containsKey("extents") ? SceneTools.vector(args.get("extents")) : oldExtent;
            if (args.containsKey("extents") && (after!=LightProbe.AreaType.OrientedBox || Math.min(extent.x,Math.min(extent.y,extent.z))<=0))
                throw new IllegalArgumentException("Expected positive extents for an oriented box");
            edits.add(new Update(() -> area(probe,after,radius,extent,oldRotation),
                    () -> area(probe,before,radius,oldExtent,oldRotation)));
        }
        if (args.containsKey("innerAngle") || args.containsKey("outerAngle")) {
            if (!(l instanceof SpotLight spot)) throw invalid(l,"cone angles");
            float inner = angle(args.getOrDefault("innerAngle",spot.getSpotInnerAngle()));
            float outer = angle(args.getOrDefault("outerAngle",spot.getSpotOuterAngle()));
            if (inner > outer) throw new IllegalArgumentException("Expected innerAngle <= outerAngle");
            edits.add(update(spot::setSpotInnerAngle,spot.getSpotInnerAngle(),inner));
            edits.add(update(spot::setSpotOuterAngle,spot.getSpotOuterAngle(),outer));
        }
        for (var entry : args.entrySet()) {
            Object value = entry.getValue();
            switch (entry.getKey()) {
                case "id","type","lightId","innerAngle","outerAngle","areaType","extents" -> {}
                case "name" -> edits.add(update(l::setName, l.getName(), SceneTools.string(args,"name")));
                case "enabled" -> {
                    if (!(value instanceof Boolean b)) throw new IllegalArgumentException("Expected boolean");
                    edits.add(update(l::setEnabled,l.isEnabled(),b));
                }
                case "color" -> {
                    var v = SceneTools.vector(value);
                    if (Math.min(v.x,Math.min(v.y,v.z)) < 0) throw new IllegalArgumentException("Expected nonnegative linear RGB");
                    edits.add(update(l::setColor,l.getColor().clone(),new ColorRGBA(v.x,v.y,v.z,l.getColor().a)));
                }
                case "direction" -> {
                    var v = SceneTools.vector(value);
                    double length = Math.hypot(Math.hypot(v.x,v.y),v.z);
                    if (length == 0) throw new IllegalArgumentException("Expected nonzero direction");
                    var d = new Vector3f((float)(v.x/length),(float)(v.y/length),(float)(v.z/length));
                    if (l instanceof DirectionalLight s) edits.add(update(s::setDirection,s.getDirection().clone(),d));
                    else if (l instanceof SpotLight s) edits.add(update(s::setDirection,s.getDirection().clone(),d));
                    else throw invalid(l,"direction");
                }
                case "position" -> {
                    var p = SceneTools.vector(value);
                    if (l instanceof PointLight s) edits.add(update(s::setPosition,s.getPosition().clone(),p));
                    else if (l instanceof SpotLight s) edits.add(update(s::setPosition,s.getPosition().clone(),p));
                    else if (l instanceof LightProbe probe) edits.add(update(probe::setPosition,probe.getPosition().clone(),p));
                    else throw invalid(l,"position");
                }
                case "radius", "range" -> {
                    if (!(value instanceof Number n) || !Float.isFinite(n.floatValue()) || n.doubleValue() < 0)
                        throw new IllegalArgumentException("Expected nonnegative finite distance");
                    if (entry.getKey().equals("radius") && l instanceof PointLight p) edits.add(update(p::setRadius,p.getRadius(),n.floatValue()));
                    else if (entry.getKey().equals("range") && l instanceof SpotLight s) edits.add(update(s::setSpotRange,s.getSpotRange(),n.floatValue()));
                    else if (entry.getKey().equals("radius") && l instanceof LightProbe probe &&
                            probe.getAreaType()==LightProbe.AreaType.Spherical && n.floatValue() > 0)
                        edits.add(update(r -> probe.getArea().setRadius(r),probe.getArea().getRadius(),n.floatValue()));
                    else throw invalid(l,entry.getKey());
                }
                default -> throw invalid(l,entry.getKey());
            }
        }
    }

    private static float angle(Object value) {
        if (value instanceof Number n && n.floatValue() >= 0 && n.floatValue() < Math.PI/2) return n.floatValue();
        throw new IllegalArgumentException("Expected cone half-angle in radians in [0, pi/2)");
    }

    private static void area(LightProbe probe,LightProbe.AreaType type,float radius,Vector3f extents,com.jme3.math.Quaternion rotation) {
        probe.setAreaType(type);
        probe.getArea().setCenter(probe.getPosition());
        if (probe.getArea() instanceof OrientedBoxProbeArea box) {
            box.setExtent(extents);
            box.setRotation(rotation);
        } else probe.getArea().setRadius(radius);
    }

    private static IllegalArgumentException invalid(Light light,String field) {
        return new IllegalArgumentException(field + " is unavailable on " + light.getType());
    }

    private static boolean scalar(Object v) {
        return v instanceof String || v instanceof Integer || v instanceof Long || v instanceof Float || v instanceof Boolean;
    }
    private static String type(Object v) {
        return v instanceof Integer ? "Int" : v.getClass().getSimpleName();
    }
    private static Object parse(Map<String,Object> args) {
        var math=PropertyValues.MATH.get(SceneTools.string(args,"type"));
        if (math!=null) return PropertyValues.decode(math,args.get("value"));
        if (!(args.get("value") instanceof String v)) throw new IllegalArgumentException("Supply value as text");
        return switch (SceneTools.string(args,"type")) {
            case "String" -> v;
            case "Int" -> Integer.valueOf(v);
            case "Long" -> Long.valueOf(v);
            case "Float" -> {
                float f = Float.parseFloat(v);
                if (!Float.isFinite(f)) throw new IllegalArgumentException("Expected finite Float");
                yield f;
            }
            case "Boolean" -> {
                if (!v.equalsIgnoreCase("true") && !v.equalsIgnoreCase("false")) throw new IllegalArgumentException("Expected true or false");
                yield Boolean.valueOf(v);
            }
            default -> throw new IllegalArgumentException("Unsupported user-data type");
        };
    }
}
