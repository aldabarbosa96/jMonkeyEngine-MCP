package com.jme3.gde.mcp;

import com.jme3.asset.TextureKey;
import com.jme3.gde.core.scene.*;
import com.jme3.material.Material;
import com.jme3.math.Vector3f;
import com.jme3.scene.*;
import com.jme3.terrain.geomipmap.*;
import com.jme3.terrain.geomipmap.lodcalc.DistanceLodCalculator;
import com.jme3.terrain.heightmap.*;
import com.jme3.texture.*;
import com.jme3.texture.plugins.AWTLoader;
import com.jme3.util.SkyFactory;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;
import jme3tools.converters.ImageToAwt;

final class TerrainProcessing {
    private static final List<String> ALPHAS=List.of("AlphaMap","AlphaMap_1","AlphaMap_2");

    static Spatial create(String op,com.jme3.gde.core.assets.ProjectAssetManager manager,Map<String,Object> opts,ProcessingAssets files) throws Exception {
        String name=(String)opts.getOrDefault("name",op.equals("sky")?"Sky":"Terrain");
        if(op.equals("sky")) {
            var scale=SceneTools.vector(opts.getOrDefault("normalScale",List.of(1,1,1)));
            Spatial sky;
            if(opts.containsKey("texture")) {
                if(opts.containsKey("west") || opts.containsKey("east") || opts.containsKey("top") || opts.containsKey("bottom") || opts.containsKey("south") || opts.containsKey("north")) throw new IllegalArgumentException("Choose a single map or six faces");
                String asset=(String)opts.get("texture");
                var type=SkyFactory.EnvMapType.valueOf((String)opts.getOrDefault("mode","SphereMap"));
                var key=new TextureKey(asset,(boolean)opts.getOrDefault("flipY",false));
                files.read(asset);
                key.setGenerateMips(true);
                if(type==SkyFactory.EnvMapType.CubeMap) key.setTextureTypeHint(Texture.Type.CubeMap);
                sky=SkyFactory.createSky(manager,manager.loadTexture(key),scale,type);
            } else {
                var faces=new ArrayList<Texture>();
                if(opts.containsKey("mode")) throw new IllegalArgumentException("mode applies to a single sky texture");
                for(String f:List.of("west","east","north","south","top","bottom"))
                    faces.add(files.texture(manager,SceneTools.string(opts,f),(boolean)opts.getOrDefault("flipY",false)));
                sky=SkyFactory.createSky(manager,faces.get(0),faces.get(1),faces.get(2),faces.get(3),faces.get(4),faces.get(5),scale);
            }
            sky.setName(name); return sky;
        }
        int size=dimension(opts,"size",129,3,2049,true);
        int patch=dimension(opts,"patchSize",Math.min(size,65),3,size,true);
        int alpha=dimension(opts,"alphaSize",256,1,4096,false);
        AbstractHeightMap map=null;
        if(opts.containsKey("heightMap")) {
            if(opts.containsKey("hills")) throw new IllegalArgumentException("Choose an image or generated hills");
            var image=files.texture(manager,(String)opts.get("heightMap"),false).getImage();
            if(image.getWidth()!=size || image.getHeight()!=size) throw new IllegalArgumentException("Height image dimensions must equal terrain size");
            map=new ImageBasedHeightMap(image,(float)number(opts,"heightScale",1,0,Float.MAX_VALUE));
        } else if(opts.containsKey("hills")) {
            float min=number(opts,"minRadius",2,0,size);
            float max=number(opts,"maxRadius",Math.max(min,size/4),min,size);
            if(min<=0 || opts.containsKey("seed") && opts.containsKey("flattening")) throw new IllegalArgumentException("Use positive radii and one hill seed");
            // The SDK wizard passes its signed byte named flattening as the generator's seed.
            long seed=((Number)opts.getOrDefault("seed",opts.getOrDefault("flattening",0))).longValue();
            map=new HillHeightMap(size,(int)number(opts,"hills",10,1,10000),min,max,seed);
        }
        if(map!=null) {
            if(!map.load()) throw new IllegalArgumentException("Failed to load terrain heights");
            float smooth=number(opts,"smooth",0,0,1);
            if(smooth>0) map.smooth(smooth,2);
        }
        TerrainQuad q=new TerrainQuad(name,patch,size,map==null?null:map.getHeightMap());
        String prefix=(String)opts.getOrDefault("destination","Textures/terrain-alpha/"+name);
        Material mat=new Material(manager,"Common/MatDefs/Terrain/TerrainLighting.j3md");
        for(int i=0;i<ALPHAS.size();i++) {
            var img=new BufferedImage(alpha,alpha,BufferedImage.TYPE_INT_ARGB);
            if(i==0) Arrays.fill(((java.awt.image.DataBufferInt)img.getRaster().getDataBuffer()).getData(),0x00ff0000);
            String asset=prefix+"-alphablend"+i+".png";
            files.add(asset,png(img));
            var texture=new Texture2D(new AWTLoader().load(img,false)); texture.setKey(new TextureKey(asset,false));
            mat.setTexture(ALPHAS.get(i),texture);
        }
        Texture diffuse;
        if(opts.containsKey("texture")) diffuse=files.texture(manager,(String)opts.get("texture"),true).clone();
        else {
            String builtIn="com/jme3/gde/terraineditor/dirt.jpg";
            var module=ProcessorRegistry.loaded().get(ProcessorRegistry.providers.get("terrain"));
            try(var in=module.getClass().getClassLoader().getResourceAsStream(builtIn)) {
                if(in==null) throw new IOException("Terrain module default texture unavailable");
                var bytes=in.readAllBytes();
                String asset=prefix+"-diffuse.jpg"; files.add(asset,bytes);
                diffuse=new Texture2D(new AWTLoader().load(new ByteArrayInputStream(bytes),true));
                diffuse.setKey(new TextureKey(asset,true));
            }
        }
        diffuse.setWrap(Texture.WrapMode.Repeat);
        mat.setTexture("DiffuseMap",diffuse); mat.setFloat("DiffuseMap_0_scale",16.0625f);
        mat.setBoolean("WardIso",true); mat.setFloat("Shininess",.01f);
        q.setMaterial(mat);
        var control=new TerrainLodControl(q,SceneApplication.getApplication().getCamera());
        control.setLodCalculator(new DistanceLodCalculator(patch,2.7f)); q.addControl(control);
        return q;
    }

    private static int dimension(Map<String,Object> opts,String key,int standard,int min,int max,boolean plusOne) {
        int value=(int)number(opts,key,standard,min,max);
        if(Integer.bitCount(plusOne?value-1:value)!=1) throw new IllegalArgumentException("Invalid "+key);
        return value;
    }
    private static float number(Map<String,Object> opts,String key,Number standard,float min,float max) {
        return SceneMedia.number(key,opts.getOrDefault(key,standard),min,max);
    }
    private static byte[] png(BufferedImage img) throws IOException {
        var out=new ByteArrayOutputStream(); if(!ImageIO.write(img,"png",out)) throw new IOException("PNG writer unavailable");
        return out.toByteArray();
    }
    static void atlasTextures(Geometry atlas,Map<String,Object> opts,ProcessingAssets files) throws IOException {
        for(String param:List.of("DiffuseMap","NormalMap","SpecularMap")) {
            var binding=atlas.getMaterial().getTextureParam(param);
            if(binding==null) continue;
            var t=binding.getTextureValue();
            if(opts.containsKey("destination")) {
                String asset=opts.get("destination")+"-"+param+".png";
                files.add(asset,png(ImageToAwt.convert(t.getImage(),false,true,0)));
                t.setKey(new TextureKey(asset,false));
            } else t.setKey(null);
        }
    }

    // Image.clone() shares its data buffers. A rename must also preserve uncommitted brush pixels.
    static void snapshotAlphas(TerrainQuad terrain,Map<String,Texture> snapshot) {
        for(String param:ALPHAS) {
            var binding=terrain.getMaterial().getTextureParam(param);
            if(binding==null) continue;
            var t=binding.getTextureValue().clone();
            var img=t.getImage().clone();
            var source=img.getData(0).duplicate().clear();
            var buffer=com.jme3.util.BufferUtils.createByteBuffer(source.remaining());
            buffer.put(source).flip();
            img.setData(0,buffer);
            t.setImage(img);
            snapshot.put(param,t);
        }
    }

    static void verifyAlphas(TerrainQuad terrain,Map<String,Texture> snapshot) {
        for(var e:snapshot.entrySet()) {
            var binding=terrain.getMaterial().getTextureParam(e.getKey());
            if(binding==null || !binding.getTextureValue().getImage().getData(0).duplicate().clear()
                    .equals(e.getValue().getImage().getData(0).duplicate().clear()))
                throw new IllegalStateException("Blend map changed during rename");
        }
    }

    static TerrainQuad renamed(Spatial input,Map<String,Object> opts,ProcessingAssets files,Map<String,Texture> snapshot) throws IOException {
        if(!(input instanceof TerrainQuad q)) throw new IllegalArgumentException("Select a terrain");
        String name=SceneTools.string(opts,"name");
        var original=q.getMaterial();
        if(original==null) throw new IllegalArgumentException("Terrain has no shared material to rename");
        q.depthFirstTraversal(s->{
            if(s instanceof TerrainPatch patch && patch.getMaterial()!=original)
                throw new IllegalArgumentException("Terrain patches use different materials");
        });
        var mat=original.clone();
        String prefix=(String)opts.getOrDefault("destination","Textures/terrain-alpha/"+name);
        for(int i=0;i<ALPHAS.size();i++) {
            String param=ALPHAS.get(i);
            var binding=mat.getTextureParam(param);
            if(binding==null) continue;
            var t=(snapshot==null ? binding.getTextureValue() : snapshot.get(param)).clone();
            if(!(t.getKey() instanceof TextureKey key)) throw new IllegalArgumentException("Alpha map has no asset reference");
            String dest=prefix+"-alphablend"+i+".png";
            String source=key.getName();
            byte[] bytes;
            if(snapshot!=null) bytes=png(com.jme3.gde.terraineditor.api.TerrainPaint.imageForSave(t));
            else if(source.toLowerCase(Locale.ROOT).endsWith(".png")) bytes=files.read(source.startsWith("/") ? source.substring(1) : source);
            else bytes=png(ImageToAwt.convert(t.getImage(),false,true,0));
            files.add(dest,bytes);
            var next=new TextureKey(dest,key.isFlipY()); next.setGenerateMips(key.isGenerateMips());
            next.setAnisotropy(key.getAnisotropy()); next.setTextureTypeHint(key.getTextureTypeHint());
            t.setKey(next); mat.setTexture(param,t);
        }
        q.setName(name); q.setMaterial(mat); return q;
    }

    static SceneTools.Change change(String op,String id,Spatial owner,Map<String,Object> opts,Spatial product,Map<String,Object> result) {
        if(!(owner instanceof TerrainQuad q)) throw new IllegalArgumentException("Select a TerrainQuad or TerrainGrid");
        if(op.equals("renameTerrain")) {
            var next=(TerrainQuad)product; var before=q.getMaterial(); String old=q.getName();
            if(q.getParent()!=null && q.getParent().getChild(next.getName())!=null) throw new IllegalArgumentException("Terrain name already exists");
            result.put("name",next.getName());
            return new SceneTools.Change(id,List.of(q),()->{q.setName(next.getName());q.setMaterial(next.getMaterial());},
                    ()->{q.setName(old);q.setMaterial(before);},true);
        }
        if(opts.isEmpty()) throw new IllegalArgumentException("Supply at least one terrain property");
        var set=new ArrayList<Runnable>(); var undo=new ArrayList<Runnable>();
        if(opts.containsKey("quadrant")) {
            short before=(short)q.getQuadrant(), after=(short)number(opts,"quadrant",0,0,4);
            set.add(()->q.setQuadrant(after)); undo.add(()->q.setQuadrant(before));
        }
        var c=q.getControl(TerrainLodControl.class);
        if(opts.containsKey("enabled")) {
            if(c==null) throw new IllegalArgumentException("No TerrainLodControl");
            boolean before=c.isEnabled(), after=(boolean)opts.get("enabled");
            set.add(()->c.setEnabled(after)); undo.add(()->c.setEnabled(before));
        }
        if(opts.containsKey("multiplier")) {
            if(c==null || !(c.getLodCalculator() instanceof DistanceLodCalculator calc)) throw new IllegalArgumentException("No distance LOD calculator");
            float before=calc.getLodMultiplier(),after=number(opts,"multiplier",2.7,Float.MIN_NORMAL,Float.MAX_VALUE);
            set.add(()->calc.setLodMultiplier(after));undo.add(()->calc.setLodMultiplier(before));
        }
        return new SceneTools.Change(id,List.of(q),()->set.forEach(Runnable::run),()->undo.forEach(Runnable::run),true);
    }

    static void inspect(TerrainQuad q,Map<String,Object> result,List<TerrainPatch> patches) {
        var info=new LinkedHashMap<String,Object>();
        info.put("size",q.getTerrainSize());info.put("patchSize",q.getPatchSize());info.put("maxLod",q.getMaxLod());info.put("quadrant",q.getQuadrant());
        info.put("patches",patches.size()); info.put("cachedEntropyPatches",patches.stream().filter(p->p.copyLodEntropies()!=null).count());
        if(q instanceof TerrainGrid grid && grid.getCurrentCell()!=null) info.put("cell",SceneMedia.xyz(grid.getCurrentCell()));
        var c=q.getControl(TerrainLodControl.class);
        if(c!=null) {
            info.put("enabled",c.isEnabled());
            if(c.getLodCalculator() instanceof DistanceLodCalculator calc) info.put("multiplier",calc.getLodMultiplier());
        }
        var material=q.getMaterial();
        var maps=new TreeMap<String,String>();
        if(material!=null) for(String param:ALPHAS) {
            var binding=material.getTextureParam(param);
            if(binding!=null && binding.getTextureValue().getKey()!=null) maps.put(param,binding.getTextureValue().getKey().getName());
        }
        info.put("alphaMaps",maps);result.put("terrain",info);
    }

    static void validateNavigation(Node n,Map<String,Object> opts) {
        if(n.getTriangleCount()==0) throw new IllegalArgumentException("Empty navigation input");
        double cell=((Number)opts.getOrDefault("cellSize",1f)).doubleValue();
        if(n.getWorldBound() instanceof com.jme3.bounding.BoundingBox box) {
            double columns=Math.ceil(2*box.getXExtent()/cell)+1, rows=Math.ceil(2*box.getZExtent()/cell)+1;
            if(columns*rows>Math.min(16_000_000L,Runtime.getRuntime().maxMemory()/128))
                throw new IllegalArgumentException("Navigation grid exceeds memory budget. Increase cellSize or select a smaller area");
        }
        for(var e:opts.entrySet()) if(e.getValue() instanceof Number value) {
            if(value.doubleValue()<0 || Set.of("cellSize","cellHeight","minTraversableHeight").contains(e.getKey()) && value.doubleValue()==0 ||
                    e.getKey().equals("maxTraversableSlope") && value.doubleValue()>90 ||
                    e.getKey().equals("maxVertsPerPoly") && (value.intValue()<3 || value.intValue()>12))
                throw new IllegalArgumentException("Invalid navigation setting "+e.getKey());
        }
    }
}
