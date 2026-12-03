package com.jme3.gde.mcp;

import com.jme3.effect.shapes.*;
import com.jme3.effect.influencers.*;
import com.jme3.math.Vector3f;
import com.jme3.scene.*;
import java.util.*;
import java.util.function.Function;

final class ParticleSettings {
    private ParticleSettings() {}

    static EmitterShape shape(Object raw,Function<String,Spatial> find) {
        if (!(raw instanceof Map<?,?> m)) throw new IllegalArgumentException("Expected shape object");
        return switch (String.valueOf(m.get("type"))) {
            case "point" -> new EmitterPointShape(SceneTools.vector(m.get("point")));
            case "sphere" -> new EmitterSphereShape(SceneTools.vector(m.get("center")),SceneMedia.number("radius",m.get("radius"),0,Float.MAX_VALUE));
            case "box" -> {
                var min=SceneTools.vector(m.get("min"));
                var max=SceneTools.vector(m.get("max"));
                if (min.x>max.x || min.y>max.y || min.z>max.z) throw new IllegalArgumentException("Inverted box");
                yield new EmitterBoxShape(min,max);
            }
            case "meshVertex","meshFace","meshConvex" -> {
                if (!(find.apply((String)m.get("geometryId")) instanceof Geometry g) || g.getMesh()==null ||
                        g instanceof com.jme3.effect.ParticleEmitter || g.getMesh().getTriangleCount()==0)
                    throw new IllegalArgumentException("Choose a nonempty triangle geometry");
                var meshes=List.of(g.getMesh());
                yield switch ((String)m.get("type")) {
                    case "meshVertex" -> new EmitterMeshVertexShape(meshes);
                    case "meshFace" -> new EmitterMeshFaceShape(meshes);
                    default -> new EmitterMeshConvexHullShape(meshes);
                };
            }
            default -> throw new IllegalArgumentException("Unknown emission shape");
        };
    }

    static Map<String,Object> describe(EmitterShape shape) {
        if (shape instanceof EmitterSphereShape s) return Map.of("type","sphere","center",SceneMedia.xyz(s.getCenter()),"radius",s.getRadius());
        if (shape instanceof EmitterPointShape s) return Map.of("type","point","point",SceneMedia.xyz(s.getPoint()));
        if (shape instanceof EmitterBoxShape s) return Map.of("type","box","min",SceneMedia.xyz(s.getMin()),"max",SceneMedia.xyz(s.getMin().add(s.getLen())));
        return Map.of("type",shape instanceof EmitterMeshConvexHullShape ? "meshConvex" : shape instanceof EmitterMeshFaceShape ? "meshFace" :
                shape instanceof EmitterMeshVertexShape ? "meshVertex" : shape.getClass().getName());
    }

    static ParticleInfluencer influencer(Object raw,com.jme3.gde.core.assets.ProjectAssetManager manager,String id,Spatial owner) {
        if (!(raw instanceof Map<?,?> m)) throw new IllegalArgumentException("Expected influencer object");
        if ("project".equals(m.get("type"))) {
            if (!(m.get("className") instanceof String name) || !Set.of("type","className","properties").containsAll(m.keySet()))
                throw new IllegalArgumentException("Expected project influencer className and optional properties");
            var value=ProjectTypes.create(manager,name,ParticleInfluencer.class);
            if (!manager.getClassLoaders().contains(value.getClass().getClassLoader())) throw new IllegalArgumentException("Choose a compiled project class");
            if (m.containsKey("properties")) {
                if (!(m.get("properties") instanceof Map<?,?> properties)) throw new IllegalArgumentException("Expected an object of property values");
                properties.forEach((key,v)->ProjectTypes.edit(manager,owner,value,Map.of("id",id,"property",key,"value",v)).redo().run());
            }
            return value;
        }
        ParticleInfluencer inf=switch(String.valueOf(m.get("type"))) {
            case "radial" -> new RadialParticleInfluencer();
            case "newtonian" -> new NewtonianParticleInfluencer();
            case "default" -> new DefaultParticleInfluencer();
            case "empty" -> new EmptyParticleInfluencer();
            default -> throw new IllegalArgumentException("Unknown influencer");
        };
        var allowed=describe(inf).keySet();
        for (var key:m.keySet()) if (!allowed.contains(key)) throw new IllegalArgumentException("Invalid influencer field: "+key);
        if (m.containsKey("velocity")) inf.setInitialVelocity(SceneTools.vector(m.get("velocity")));
        if (m.containsKey("variation")) inf.setVelocityVariation(SceneMedia.number("variation",m.get("variation"),0,1));
        if (inf instanceof RadialParticleInfluencer r) {
            if (m.containsKey("origin")) r.setOrigin(SceneTools.vector(m.get("origin")));
            if (m.containsKey("horizontal")) r.setHorizontal((Boolean)m.get("horizontal"));
            if (m.containsKey("radialVelocity")) r.setRadialVelocity(number(m,"radialVelocity"));
        }
        if (inf instanceof NewtonianParticleInfluencer n) {
            if (m.containsKey("normalVelocity")) n.setNormalVelocity(number(m,"normalVelocity"));
            if (m.containsKey("surfaceTangentFactor")) n.setSurfaceTangentFactor(number(m,"surfaceTangentFactor"));
            if (m.containsKey("surfaceTangentRotation")) n.setSurfaceTangentRotation(number(m,"surfaceTangentRotation"));
        }
        return inf;
    }

    private static float number(Map<?,?> m,String key) { return SceneMedia.number(key,m.get(key),-Float.MAX_VALUE,Float.MAX_VALUE); }

    static Map<String,Object> describe(ParticleInfluencer inf) {
        var result=new LinkedHashMap<String,Object>();
        if (inf instanceof EmptyParticleInfluencer) return Map.of("type","empty");
        if (inf instanceof NewtonianParticleInfluencer n) {
            result.put("type","newtonian");
            result.put("normalVelocity",n.getNormalVelocity());
            result.put("surfaceTangentFactor",n.getSurfaceTangentFactor());
            result.put("surfaceTangentRotation",n.getSurfaceTangentRotation());
        } else {
            result.put("type",inf instanceof RadialParticleInfluencer ? "radial" : "default");
            result.put("velocity",SceneMedia.xyz(inf.getInitialVelocity()));
        }
        result.put("variation",inf.getVelocityVariation());
        if (inf instanceof RadialParticleInfluencer r) {
            result.put("origin",SceneMedia.xyz(r.getOrigin()));
            result.put("horizontal",r.isHorizontal());
            result.put("radialVelocity",r.getRadialVelocity());
        }
        return result;
    }
}
