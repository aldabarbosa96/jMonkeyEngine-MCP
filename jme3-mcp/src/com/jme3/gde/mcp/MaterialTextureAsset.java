package com.jme3.gde.mcp;

import java.io.ByteArrayInputStream;
import java.nio.file.*;
import java.util.Base64;
import java.util.Map;
import javax.imageio.ImageIO;
import org.openide.filesystems.FileUtil;

final class MaterialTextureAsset {
    /** Import a PNG as an independent project asset, without overwriting existing resources. */
    static Object store(String operation, Map<String,Object> args) throws Exception {
        String revision=SceneTools.string(args,"revision");
        var doc=SceneTools.onEdt(()->{
            var snapshot=MaterialInspector.snapshot();
            MaterialWorkflow.check(snapshot,revision);
            return snapshot;
        });
        String key=SceneTools.string(args,"asset");
        MaterialDocuments.relative(key,".png");
        Path root=FileUtil.toFile(doc.manager().getAssetFolder()).toPath().toRealPath();
        Path requested=root.resolve(key);
        Path parent=requested.getParent().toRealPath();
        if(!parent.startsWith(root)) throw new IllegalArgumentException("Destination outside project");
        Path target=parent.resolve(requested.getFileName());
        String encoded=SceneTools.string(args,"png");
        if(encoded.length()>16*1024*1024) throw new IllegalArgumentException("PNG exceeds 12 MiB");
        var bytes=Base64.getDecoder().decode(encoded);
        var reader=ImageIO.getImageReadersByFormatName("png").next();
        Path stage=Files.createTempFile(parent,".texture-",".tmp");
        try(var stream=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))){
            reader.setInput(stream);
            if((long)reader.getWidth(0)*reader.getHeight(0)>16777216L) throw new IllegalArgumentException("PNG exceeds 16 megapixels");
            var image=reader.read(0);
            ImageIO.write(image,"png",stage.toFile());
            return SceneTools.onEdt(()->{
                MaterialWorkflow.check(MaterialInspector.snapshot(),revision);
                Files.move(stage,target);
                FileUtil.refreshFor(target.toFile());
                return Map.of("asset",key,"width",image.getWidth(),"height",image.getHeight());
            });
        }finally{reader.dispose();Files.deleteIfExists(stage);}
    }
}
