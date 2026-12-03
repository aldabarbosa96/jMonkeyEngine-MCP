package com.jme3.gde.mcp;

import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.material.Material;
import com.jme3.math.*;
import com.jme3.scene.*;
import com.jme3.scene.shape.*;
import com.jme3.scene.debug.WireBox;
import com.jme3.scene.debug.WireSphere;
import java.util.*;

final class PrimitiveFactory {
    static final List<String> SHAPES = List.of("box","sphere","cylinder","line","quad","wireBox","wireSphere");

    static Geometry create(SceneRequest scene, Map<String,Object> args) {
        String shape = SceneTools.string(args,"shape");
        var allowed = new HashSet<>(List.of("shape","name","parent","materialDefinition","color","randomColor"));
        allowed.addAll(switch (shape) {
            case "box","wireBox" -> List.of("extents");
            case "sphere" -> List.of("radius","zSamples","radialSamples","evenSlices","interior");
            case "cylinder" -> List.of("radius","height","zSamples","radialSamples","closed","inverted");
            case "wireSphere" -> List.of("radius");
            case "line" -> List.of("start","end");
            case "quad" -> List.of("width","height","centered","flipCoords");
            default -> throw new IllegalArgumentException("Unknown shape");
        });
        if (!allowed.containsAll(args.keySet())) throw new IllegalArgumentException("Incompatible shape parameters");
        Mesh mesh = switch (shape) {
            case "box","wireBox" -> {
                var e = SceneTools.vector(args.getOrDefault("extents",List.of(.5,.5,.5)));
                if (Math.min(e.x,Math.min(e.y,e.z))<=0) throw new IllegalArgumentException("Expected positive half extents");
                yield shape.equals("box") ? new Box(e.x,e.y,e.z) : new WireBox(e.x,e.y,e.z);
            }
            case "sphere" -> new Sphere(samples(args,"zSamples",16,3),samples(args,"radialSamples",24,3),
                    size(args,"radius",.5f),flag(args,"evenSlices"),flag(args,"interior"));
            case "cylinder" -> new Cylinder(samples(args,"zSamples",2,2),samples(args,"radialSamples",24,3),
                    size(args,"radius",.5f),size(args,"height",1),flag(args,"closed"),flag(args,"inverted"));
            case "wireSphere" -> new WireSphere(size(args,"radius",.5f));
            case "line" -> {
                var start = SceneTools.vector(args.getOrDefault("start",List.of(0,0,0)));
                var end = SceneTools.vector(args.getOrDefault("end",List.of(1,0,0)));
                if (start.equals(end)) throw new IllegalArgumentException("Line endpoints coincide");
                yield new com.jme3.scene.shape.Line(start,end);
            }
            default -> flag(args,"centered") ? new CenterQuad(size(args,"width",1),size(args,"height",1),flag(args,"flipCoords"))
                    : new Quad(size(args,"width",1),size(args,"height",1),flag(args,"flipCoords"));
        };
        String definition = (String)args.getOrDefault("materialDefinition","Common/MatDefs/Misc/Unshaded.j3md");
        String parameter = switch (definition) {
            case "Common/MatDefs/Misc/Unshaded.j3md" -> "Color";
            case "Common/MatDefs/Light/Lighting.j3md" -> "Diffuse";
            case "Common/MatDefs/Light/PBRLighting.j3md" -> "BaseColor";
            default -> throw new IllegalArgumentException("Choose a native primitive material definition");
        };
        var material = new Material(scene.getManager(),definition);
        ColorRGBA color = ColorRGBA.White.clone();
        if (flag(args,"randomColor")) {
            if (args.containsKey("color")) throw new IllegalArgumentException("Choose color or randomColor");
            color = ColorRGBA.randomColor();
        } else if (args.containsKey("color")) {
            if (!(args.get("color") instanceof List<?> list) || list.size()!=4) throw new IllegalArgumentException("Expected RGBA");
            float[] c = new float[4];
            for (int i=0;i<4;i++) {
                if (!(list.get(i) instanceof Number n) || !(n.doubleValue()>=0 && n.doubleValue()<=1))
                    throw new IllegalArgumentException("Expected RGBA channels in [0,1]");
                c[i]=n.floatValue();
            }
            color.set(c[0],c[1],c[2],c[3]);
        }
        if (parameter.equals("Diffuse")) material.setBoolean("UseMaterialColors",true);
        material.setColor(parameter,color);
        var geometry = new Geometry(SceneTools.string(args,"name"),mesh);
        geometry.setMaterial(material);
        return geometry;
    }
    private static boolean flag(Map<String,Object> a,String key) {
        if (a.getOrDefault(key,false) instanceof Boolean b) return b;
        throw new IllegalArgumentException("Expected boolean for "+key);
    }
    private static int samples(Map<String,Object> a,String key,int fallback,int min) {
        if (a.getOrDefault(key,fallback) instanceof Number n && n.doubleValue()==n.intValue()
                && n.intValue()>=min && n.intValue()<=256) return n.intValue();
        throw new IllegalArgumentException(key+" outside supported tessellation range");
    }
    private static float size(Map<String,Object> a,String key,float fallback) {
        if (a.getOrDefault(key,fallback) instanceof Number n && Float.isFinite(n.floatValue()) && n.floatValue()>0) return n.floatValue();
        throw new IllegalArgumentException("Expected a positive finite "+key);
    }
}
