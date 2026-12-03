package com.jme3.gde.terraineditor.api;

import com.jme3.asset.TextureKey;
import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.terraineditor.tools.PaintTerrainToolAction;
import com.jme3.math.Vector3f;
import com.jme3.terrain.geomipmap.TerrainQuad;
import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import javax.imageio.ImageIO;
import org.openide.filesystems.FileUtil;

/** Storage and brush operations for the native TerrainLighting blend maps. */
public final class TerrainPaint {
    private TerrainPaint() {}

    public static void stamp(TerrainQuad terrain,int layer,int x,int z,float radius,float weight) {
        int half=terrain.getTerrainSize()/2;
        var scale=terrain.getWorldScale();
        new PaintTerrainToolAction().paintTexture(terrain,new Vector3f((x-half)*scale.x,0,(z-half)*scale.z),radius,weight,layer);
    }

    public static int offset(Image image,int channel) {
        return switch (image.getFormat()) {
            case RGBA8 -> channel;
            case ABGR8 -> 3-channel;
            default -> throw new IllegalArgumentException("Expected an RGBA8 or ABGR8 blend map");
        };
    }

    public static Path destination(ProjectAssetManager manager,Texture texture) throws IOException {
        if (!(texture.getKey() instanceof TextureKey key)) throw new IOException("Blend map needs a project PNG");
        String asset=key.getName();
        if (asset.startsWith("/")) asset=asset.substring(1); // legacy SDK asset keys
        if (!asset.toLowerCase(java.util.Locale.ROOT).endsWith(".png") || asset.contains(":") || asset.contains("\\")
                || java.util.Arrays.stream(asset.split("/",-1)).anyMatch(s->s.isBlank() || s.equals(".") || s.equals("..")))
            throw new IOException("Expected a relative project PNG");
        var root=FileUtil.toFile(manager.getAssetFolder()).toPath().toRealPath();
        var path=root.resolve(asset);
        if (!path.getParent().toRealPath().startsWith(root) || Files.isSymbolicLink(path) ||
                !Files.isRegularFile(path) || !Files.isWritable(path)) throw new IOException("Blend map unavailable: "+asset);
        return path;
    }

    public static BufferedImage imageForSave(Texture texture) {
        var image=texture.getImage();
        var data=image.getData(0);
        int width=image.getWidth(),height=image.getHeight();
        var png=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
        boolean flip=((TextureKey)texture.getKey()).isFlipY();
        int r=offset(image,0),g=offset(image,1),b=offset(image,2),a=offset(image,3);
        for(int y=0;y<height;y++) for(int x=0;x<width;x++) {
            int i=4*(y*width+x);
            int argb=(data.get(i+a)<<24)|((data.get(i+r)&255)<<16)|((data.get(i+g)&255)<<8)|(data.get(i+b)&255);
            png.setRGB(x,flip ? height-1-y : y,argb);
        }
        return png;
    }

    public static void write(ProjectAssetManager manager,Texture texture) throws IOException {
        var path=destination(manager,texture);
        var png=imageForSave(texture);
        var tmp=Files.createTempFile(path.getParent(),".terrain-alpha-",".png");
        try {
            if (!ImageIO.write(png,"png",tmp.toFile())) throw new IOException("PNG writer unavailable");
            Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally {Files.deleteIfExists(tmp);}
    }
}
