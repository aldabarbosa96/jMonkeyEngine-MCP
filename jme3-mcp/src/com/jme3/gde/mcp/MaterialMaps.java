package com.jme3.gde.mcp;

import com.jme3.asset.TextureKey;
import com.jme3.shader.VarType;
import com.jme3.texture.Texture;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import org.openide.filesystems.FileUtil;

final class MaterialMaps {
    static Object list() throws Exception {
        var doc=SceneTools.onEdt(MaterialInspector::snapshot);
        return Map.of("textures",Arrays.stream(doc.manager().getTextures(false)).sorted().toList(),
                "project",doc.manager().getAssetFolder().getPath());
    }

    static String vector(VarType type,Object input) {
        int count=switch(type){
            case Vector2 -> 2;
            case Vector3 -> 3;
            case Vector4 -> 4;
            default -> throw new IllegalArgumentException("Expected a declared vector");
        };
        if(!(input instanceof List<?> values) || values.size()!=count)
            throw new IllegalArgumentException("Expected "+count+" vector components");
        var literal=new StringJoiner(" ");
        for(Object value:values){
            if(!(value instanceof Number n) || !Float.isFinite(n.floatValue()))
                throw new IllegalArgumentException("Expected finite float components");
            literal.add(Float.toString(n.floatValue()));
        }
        return literal.toString();
    }

    static String texture(MaterialInspector.Snapshot doc,VarType type,Map<String,Object> args) throws Exception {
        Texture.Type dimension=switch(type){
            case Texture2D -> Texture.Type.TwoDimensional;
            case TextureCubeMap -> Texture.Type.CubeMap;
            case Texture3D -> Texture.Type.ThreeDimensional;
            case TextureArray -> Texture.Type.TwoDimensionalArray;
            default -> throw new IllegalArgumentException("Expected a texture parameter");
        };
        String asset=SceneTools.string(args,"asset");
        MaterialDocuments.relative(asset,"");
        var root=FileUtil.toFile(doc.manager().getAssetFolder()).toPath().toRealPath();
        var path=root.resolve(asset);
        if(asset.indexOf('"')>=0 || !Files.isRegularFile(path) || !path.toRealPath().startsWith(root))
            throw new IllegalArgumentException("Expected an existing texture inside the active project: "+asset);
        boolean flip=flag(args,"flipY");
        var options=new ArrayList<String>();
        if(flip)options.add("Flip");
        if(flag(args,"repeat"))options.add("Repeat");
        if(args.containsKey("wrap")){
            if(args.containsKey("repeat"))throw new IllegalArgumentException("Choose either repeat or per-axis wrap");
            if(!(args.get("wrap") instanceof Map<?,?> modes) || modes.isEmpty())throw new IllegalArgumentException("Expected wrap axes");
            for(var entry:modes.entrySet()){
                var axis=Texture.WrapAxis.valueOf(entry.getKey().toString());
                if(axis==Texture.WrapAxis.R && (dimension==Texture.Type.TwoDimensional || dimension==Texture.Type.TwoDimensionalArray))
                    throw new IllegalArgumentException("R wrap requires a 3D or cube texture");
                options.add("Wrap"+Texture.WrapMode.valueOf(entry.getValue().toString()).name()+"_"+axis);
            }
        }
        var key=new TextureKey(asset,flip);
        // DDS identifies its volume or cube layout in the file header. A cube hint alone
        // can make TextureProcessor wrap a flat PNG in a TextureCubeMap.
        if(dimension==Texture.Type.TwoDimensionalArray)key.setTextureTypeHint(dimension);
        key.setGenerateMips(true);
        if(args.containsKey("minFilter")){
            var min=Texture.MinFilter.valueOf(SceneTools.string(args,"minFilter"));
            key.setGenerateMips(min.usesMipMapLevels());
            options.add("Min"+min.name());
        }
        if(args.containsKey("magFilter"))options.add("Mag"+Texture.MagFilter.valueOf(SceneTools.string(args,"magFilter")).name());
        // Load directly: the material loader can substitute a placeholder after a missing texture.
        var loaded=doc.manager().loadTexture(key);
        if(loaded==null || loaded.getImage()==null || loaded.getType()!=dimension)
            throw new IllegalArgumentException("Texture does not match "+type+": "+asset);
        var image=loaded.getImage();
        if(dimension==Texture.Type.CubeMap && (image.getData().size()!=6 || image.getWidth()!=image.getHeight()))
            throw new IllegalArgumentException("Expected six square cubemap faces");
        if(dimension==Texture.Type.ThreeDimensional && image.getDepth()<1)
            throw new IllegalArgumentException("Expected a volume texture");
        options.add("\""+asset+"\"");
        return String.join(" ",options);
    }

    private static boolean flag(Map<String,Object> args,String key){
        Object value=args.getOrDefault(key,false);
        if(value instanceof Boolean b)return b;
        throw new IllegalArgumentException(key+" must be boolean");
    }

    static Map<String,Object> describe(Texture texture,MaterialInspector.Snapshot doc){
        var info=new LinkedHashMap<String,Object>();
        if(texture.getKey() instanceof TextureKey key){
            info.put("asset",key.getName());
            info.put("projectFilePresent",doc.manager().getAssetFolder().getFileObject(key.getName())!=null);
            info.put("flipY",key.isFlipY());
        }
        info.put("type",texture.getType().name());
        info.put("minFilter",texture.getMinFilter().name());
        info.put("magFilter",texture.getMagFilter().name());
        var wrap=new LinkedHashMap<String,String>();
        for(var axis:Texture.WrapAxis.values()){
            try{wrap.put(axis.name(),texture.getWrap(axis).name());}
            catch(IllegalArgumentException unsupported){/* Axis is absent on this texture type. */}
        }
        info.put("wrap",wrap);
        return info;
    }
}
