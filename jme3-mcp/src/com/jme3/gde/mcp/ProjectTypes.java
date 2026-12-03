package com.jme3.gde.mcp;

import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.core.util.PropertyUtils;
import java.beans.PropertyDescriptor;
import java.lang.reflect.Method;
import java.util.*;

/** Resolve compiled types through the same asset-manager loaders as the native wizard. */
final class ProjectTypes {
    private ProjectTypes() {}

    static Map<String,PropertyDescriptor> properties(ProjectAssetManager manager,Object target) {
        var result=new TreeMap<String,PropertyDescriptor>();
        if (target==null) return result;
        var type=target.getClass();
        boolean engineData=target instanceof com.jme3.export.Savable && !(target instanceof com.jme3.scene.control.Control)
                && type.getName().startsWith("com.jme3.") && type.getClassLoader()==com.jme3.export.Savable.class.getClassLoader();
        if (!engineData && !manager.getClassLoaders().contains(type.getClassLoader())) return result;
        for (var field:type.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
            var p=PropertyUtils.getPropertyDescriptor(type,field);
            if (p!=null && p.getReadMethod()!=null && p.getWriteMethod()!=null)
                result.put(p.getName(),p);
        }
        return result;
    }

    static Map<String,Object> inspect(ProjectAssetManager manager,Object target) {
        var result=new LinkedHashMap<String,Object>();
        properties(manager,target).forEach((key,p) -> {
            var entry=new LinkedHashMap<String,Object>();
            var value=invoke(p.getReadMethod(),target);
            entry.put("type",p.getPropertyType().getSimpleName());
            entry.put("editable",PropertyValues.supports(p.getPropertyType()) ||
                    com.jme3.export.Savable.class.isAssignableFrom(p.getPropertyType()));
            if (PropertyValues.supports(p.getPropertyType())) entry.put("value",PropertyValues.encode(value));
            else entry.put("children",properties(manager,value).keySet());
            if (p.getPropertyType().isEnum()) entry.put("choices",Arrays.stream(p.getPropertyType().getEnumConstants())
                    .map(e -> ((Enum<?>)e).name()).toList());
            result.put(key,entry);
        });
        return result;
    }

    static SceneTools.Change edit(ProjectAssetManager manager,com.jme3.scene.Spatial owner,Object target,Map<String,Object> args) {
        var path=SceneTools.string(args,"property").split("\\.",-1);
        var parents=new ArrayList<Parent>();
        Object bean=target;
        for (int i=0;i<path.length-1;i++) {
            var container=properties(manager,bean).get(path[i]);
            if (container==null) throw new IllegalArgumentException("Unknown property path");
            Object child=invoke(container.getReadMethod(),bean);
            if (child==null) throw new IllegalArgumentException("Empty nested property: "+path[i]);
            parents.add(new Parent(bean,container,child));
            bean=child;
        }
        var p=properties(manager,bean).get(path[path.length-1]);
        if (p==null) throw new IllegalArgumentException("Unknown editable project property");
        Object raw=args.get("value");
        Object after;
        if (com.jme3.export.Savable.class.isAssignableFrom(p.getPropertyType()) && raw instanceof Map<?,?> m &&
                m.size()==1 && m.get("className") instanceof String className)
            after=create(manager,className,p.getPropertyType().asSubclass(com.jme3.export.Savable.class));
        else after=PropertyValues.decode(p.getPropertyType(),raw);
        Object leaf=bean;
        var existing=invoke(p.getReadMethod(),leaf);
        var before=existing!=null && PropertyValues.supports(p.getPropertyType()) ?
                PropertyValues.decode(p.getPropertyType(),PropertyValues.encode(existing)) : existing;
        java.util.function.Consumer<Object> write=value -> {
            invoke(p.getWriteMethod(),leaf,value);
            for (var parent:parents.reversed()) invoke(parent.property.getWriteMethod(),parent.owner,parent.child);
        };
        return new SceneTools.Change(SceneTools.string(args,"id"),List.of(owner),
                () -> write.accept(after),() -> write.accept(before),true);
    }

    private record Parent(Object owner,PropertyDescriptor property,Object child) {}

    static Map<String,Object> inspectPath(ProjectAssetManager manager,Object target,String path) {
        Object bean=target;
        for (String segment:path.split("\\.",-1)) {
            var property=properties(manager,bean).get(segment);
            if (property==null) throw new IllegalArgumentException("Unknown property path");
            bean=invoke(property.getReadMethod(),bean);
        }
        return inspect(manager,bean);
    }

    private static Object invoke(Method method,Object target,Object... args) {
        try { return method.invoke(target,args); }
        catch (ReflectiveOperationException e) { throw new IllegalArgumentException("Project property failed: "+method.getName(),e); }
    }

    static <T> T create(ProjectAssetManager manager,String name,Class<T> contract) {
        var loaders=new ArrayList<>(manager.getClassLoaders());
        if (com.jme3.export.Savable.class.isAssignableFrom(contract) &&
                !com.jme3.scene.control.Control.class.isAssignableFrom(contract) && name.startsWith("com.jme3."))
            loaders.add(com.jme3.export.Savable.class.getClassLoader());
        for (var loader : loaders) {
            try {
                var type=Class.forName(name,false,loader).asSubclass(contract);
                if (type.getClassLoader()!=loader) continue;
                return type.getConstructor().newInstance();
            } catch (ClassNotFoundException missing) {
                continue;
            } catch (ReflectiveOperationException | ClassCastException | LinkageError failure) {
                throw new IllegalArgumentException("Expected a compiled "+contract.getSimpleName()+
                        " with a public no-argument constructor: "+name,failure);
            }
        }
        throw new IllegalArgumentException("Class unavailable in this project: "+name);
    }
}
