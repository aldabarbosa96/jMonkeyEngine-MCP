package com.jme3.gde.mcp;

import com.jme3.math.*;
import java.util.*;

/** JSON representations shared by user data and bean properties. Matrices use row order. */
final class PropertyValues {
    static final Map<String,Class<?>> MATH=Map.of("Vector2f",Vector2f.class,"Vector3f",Vector3f.class,
            "Vector4f",Vector4f.class,"Quaternion",Quaternion.class,"ColorRGBA",ColorRGBA.class,
            "Matrix3f",Matrix3f.class,"Matrix4f",Matrix4f.class,"Transform",Transform.class);

    static boolean supports(Class<?> type) {
        return type==String.class || type.isEnum() || type.isPrimitive() || type==Boolean.class ||
                type==Character.class || Set.of(Byte.class,Short.class,Integer.class,Long.class,Float.class,Double.class).contains(type)
                || MATH.containsValue(type) || type.isArray() && supports(type.componentType());
    }

    static Object encode(Object value) {
        if (value!=null && value.getClass().isArray()) {
            var result=new ArrayList<Object>(java.lang.reflect.Array.getLength(value));
            for (int i=0;i<java.lang.reflect.Array.getLength(value);i++) result.add(encode(java.lang.reflect.Array.get(value,i)));
            return result;
        }
        if (value instanceof Vector2f v) return List.of(v.x,v.y);
        if (value instanceof Vector3f v) return List.of(v.x,v.y,v.z);
        if (value instanceof Vector4f v) return List.of(v.x,v.y,v.z,v.w);
        if (value instanceof Quaternion q) return List.of(q.getX(),q.getY(),q.getZ(),q.getW());
        if (value instanceof ColorRGBA c) return List.of(c.r,c.g,c.b,c.a);
        if (value instanceof Transform t) return Map.of("translation",encode(t.getTranslation()),"rotation",encode(t.getRotation()),"scale",encode(t.getScale()));
        if (value instanceof Matrix3f || value instanceof Matrix4f) {
            int n=value instanceof Matrix3f ? 3 : 4;
            var result=new ArrayList<Float>(n*n);
            for (int i=0;i<n*n;i++) result.add(value instanceof Matrix3f m ? m.get(i/n,i%n) : ((Matrix4f)value).get(i/n,i%n));
            return result;
        }
        if (value instanceof Enum<?> e) return e.name();
        if (value instanceof Long || value instanceof Character) return value.toString();
        return value;
    }

    static Object decode(Class<?> type,Object value) {
        if (value==null && !type.isPrimitive()) return null;
        if (type.isArray() && supports(type.componentType()) && value instanceof List<?> list) {
            Object array=java.lang.reflect.Array.newInstance(type.componentType(),list.size());
            for (int i=0;i<list.size();i++) java.lang.reflect.Array.set(array,i,decode(type.componentType(),list.get(i)));
            return array;
        }
        if (type==String.class && value instanceof String || (type==boolean.class || type==Boolean.class) && value instanceof Boolean) return value;
        if ((type==char.class || type==Character.class) && value instanceof String s && s.length()==1) return s.charAt(0);
        if (type.isEnum() && value instanceof String s) return Arrays.stream(type.getEnumConstants())
                .filter(e -> ((Enum<?>)e).name().equals(s)).findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown enum choice"));
        if (type==Transform.class && value instanceof Map<?,?> m && m.keySet().equals(Set.of("translation","rotation","scale")))
            return new Transform(SceneTools.vector(m.get("translation")),(Quaternion)decode(Quaternion.class,m.get("rotation")),SceneTools.vector(m.get("scale")));
        if (MATH.containsValue(type) && value instanceof List<?> list) {
            int size=type==Vector2f.class ? 2 : type==Vector3f.class ? 3 : type==Matrix3f.class ? 9 : type==Matrix4f.class ? 16 : 4;
            if (list.size()!=size) throw new IllegalArgumentException("Expected "+size+" components");
            float[] a=new float[size];
            for (int i=0;i<size;i++) a[i]=finite(list.get(i));
            if (type==Vector2f.class) return new Vector2f(a[0],a[1]);
            if (type==Vector3f.class) return new Vector3f(a[0],a[1],a[2]);
            if (type==Vector4f.class) return new Vector4f(a[0],a[1],a[2],a[3]);
            if (type==Quaternion.class) return new Quaternion(a[0],a[1],a[2],a[3]);
            if (type==ColorRGBA.class) return new ColorRGBA(a[0],a[1],a[2],a[3]);
            if (type==Matrix3f.class) { var m=new Matrix3f(); for (int i=0;i<9;i++) m.set(i/3,i%3,a[i]); return m; }
            if (type==Matrix4f.class) { var m=new Matrix4f(); for (int i=0;i<16;i++) m.set(i/4,i%4,a[i]); return m; }
        }
        if (value instanceof Number || (type==long.class || type==Long.class) && value instanceof String) {
            var number=new java.math.BigDecimal(value.toString());
            if (type==byte.class || type==Byte.class) return number.byteValueExact();
            if (type==short.class || type==Short.class) return number.shortValueExact();
            if (type==int.class || type==Integer.class) return number.intValueExact();
            if (type==long.class || type==Long.class) return number.longValueExact();
            if (type==float.class || type==Float.class) return finite(value);
            if ((type==double.class || type==Double.class) && Double.isFinite(number.doubleValue())) return number.doubleValue();
        }
        throw new IllegalArgumentException("Expected "+type.getSimpleName());
    }

    private static float finite(Object value) {
        if (value instanceof Number n && Float.isFinite(n.floatValue())) return n.floatValue();
        throw new IllegalArgumentException("Expected a finite component");
    }
}
