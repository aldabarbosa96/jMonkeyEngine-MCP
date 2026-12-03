package com.jme3.gde.mcp;

import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.gde.core.sceneexplorer.nodes.AbstractSceneExplorerNode;
import com.jme3.math.*;
import com.jme3.scene.Spatial;
import java.util.*;

/** Discover the native sheet on the EDT and sample render-owned values together. */
final class ExplorerSheets {
    static Object inspect(SceneApplication app,SceneRequest scene,Spatial target,Map<String,Object> args) throws Exception {
        org.openide.nodes.Node node = scene.getJmeNode().getChild(target);
        if (node == null) throw new IllegalStateException("Object unavailable in Scene Explorer");
        if (args.containsKey("path")) {
            if (!(args.get("path") instanceof List<?> path)) throw new IllegalArgumentException("Expected child index path");
            for (Object part:path) {
                var children=node.getChildren().getNodes(true);
                if (!(part instanceof Number n) || n.doubleValue()!=n.intValue() || n.intValue()<0 || n.intValue()>=children.length)
                    throw new IllegalArgumentException("Child path changed. Read the parent sheet again");
                node=children[n.intValue()];
            }
        }
        var sets = new ArrayList<Map<String,Object>>();
        var reads = new ArrayList<java.util.concurrent.Callable<Void>>();
        for (var set : node.getPropertySets()) {
            var fields = new ArrayList<Map<String,Object>>();
            for (var property : set.getProperties()) {
                var type = property.getValueType();
                var field = new LinkedHashMap<String,Object>();
                field.put("name",property.getName());
                field.put("label",property.getDisplayName());
                field.put("type",type.getName());
                if (property instanceof com.jme3.gde.core.properties.SceneExplorerProperty<?> nativeProperty &&
                        (type.isPrimitive() || type.isEnum() || type==String.class || type==Vector3f.class || type==Quaternion.class || type==ColorRGBA.class)) {
                    reads.add(() -> {
                        nativeProperty.syncValue();
                        Object value=nativeProperty.getValue();
                        if (value instanceof Vector3f v) value=List.of(v.x,v.y,v.z);
                        else if (value instanceof Quaternion q) value=List.of(q.getX(),q.getY(),q.getZ(),q.getW());
                        else if (value instanceof ColorRGBA c) value=List.of(c.r,c.g,c.b,c.a);
                        else if (value instanceof Enum<?> e) value=e.name();
                        field.put("value",value);
                        return null;
                    });
                }
                field.put("editorWritable",property.canWrite() && !(node instanceof AbstractSceneExplorerNode en && en.isReadOnly()));
                if (type.isEnum()) field.put("choices",Arrays.stream(type.getEnumConstants())
                        .map(value -> ((Enum<?>)value).name()).toList());
                fields.add(field);
            }
            sets.add(Map.of("name",set.getName(),"label",set.getDisplayName(),"properties",fields));
        }
        SceneTools.render(app,() -> {
            SceneTools.requireActive(app,scene);
            for (var read:reads) read.call();
            return null;
        });
        var children=Arrays.stream(node.getChildren().getNodes(true)).map(n ->
                Map.of("name",Objects.toString(n.getDisplayName(),""),"nodeType",n.getClass().getName())).toList();
        return Map.of("nodeType",node.getClass().getName(),"sets",sets,"children",children);
    }
}
