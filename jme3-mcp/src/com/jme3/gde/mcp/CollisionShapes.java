package com.jme3.gde.mcp;

import com.jme3.bullet.collision.shapes.*;
import com.jme3.bullet.util.CollisionShapeFactory;
import com.jme3.scene.Spatial;
import java.util.Map;
import java.util.Set;

/** Build the replacement completely before changing the attached physics object. */
final class CollisionShapes {
    static CollisionShape read(Spatial owner,Object value) {
        if (!(value instanceof Map<?,?> shape) || !(shape.get("type") instanceof String type))
            throw new IllegalArgumentException("Expected a shape with a type");
        Set<String> fields=switch (type) {
            case "box" -> Set.of("type","halfExtents");
            case "sphere" -> Set.of("type","radius");
            case "capsule","cone","cylinder" -> Set.of("type","radius","height","axis");
            case "hull","mesh" -> Set.of("type");
            default -> throw new IllegalArgumentException("Unknown collision shape");
        };
        if (!fields.containsAll(shape.keySet())) throw new IllegalArgumentException("Unexpected field for "+type);
        if (type.equals("hull") || type.equals("mesh")) {
            if (owner.getTriangleCount()==0) throw new IllegalArgumentException("Expected geometry with triangles");
            return type.equals("hull") ? CollisionShapeFactory.createMergedHullShape(owner) : CollisionShapeFactory.createMergedMeshShape(owner);
        }
        if (type.equals("box")) {
            var extents=SceneTools.vector(shape.get("halfExtents"));
            if (Math.min(extents.x,Math.min(extents.y,extents.z))<=0) throw new IllegalArgumentException("Expected positive half extents");
            return new BoxCollisionShape(extents);
        }
        float radius=positive(shape.get("radius"));
        if (type.equals("sphere")) return new SphereCollisionShape(radius);
        float height=positive(shape.get("height"));
        int axis=switch (String.valueOf(shape.containsKey("axis") ? shape.get("axis") : "y")) {
            case "x" -> 0;
            case "y" -> 1;
            case "z" -> 2;
            default -> throw new IllegalArgumentException("Expected axis x, y or z");
        };
        return switch (type) {
            case "cone" -> new ConeCollisionShape(radius,height,axis);
            case "cylinder" -> new CylinderCollisionShape(radius,height,axis);
            default -> new CapsuleCollisionShape(radius,height,axis);
        };
    }

    private static float positive(Object value) {
        if (value instanceof Number n && Float.isFinite(n.floatValue()) && n.floatValue()>0) return n.floatValue();
        throw new IllegalArgumentException("Expected a positive finite dimension");
    }
}
