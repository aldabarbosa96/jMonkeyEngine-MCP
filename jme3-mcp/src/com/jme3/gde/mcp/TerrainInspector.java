package com.jme3.gde.mcp;

import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.material.Material;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.terrain.Terrain;
import com.jme3.texture.Texture;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import com.jme3.gde.terraineditor.api.TerrainEditorAccess;
import com.jme3.math.Vector2f;
import com.jme3.terrain.geomipmap.TerrainGrid;
import com.jme3.terrain.geomipmap.TerrainQuad;
import java.util.List;

final class TerrainInspector {
    static Object inspect(String operation, Map<String,Object> args) throws Exception {
        var app = SceneTools.onEdt(SceneApplication::getApplication);
        var scene = SceneTools.onEdt(() -> {
            var current = app.getCurrentSceneRequest();
            if (current == null || !current.isDisplayed() || !TerrainEditorAccess.owns(current.getRequester())) {
                throw new IllegalStateException("Open a scene in Terrain Editor");
            }
            return current;
        });
        int selected=SceneTools.onEdt(()->TerrainEditorAccess.selectedLayer(scene.getRequester()));
        return SceneTools.render(app, () -> {
            SceneTools.requireActive(app, scene);
            var node = firstTerrain(scene.getRootNode());
            if (node == null) throw new IllegalStateException("The open scene contains no terrain");
            var terrain = (Terrain) node;
            var material = terrain.getMaterial();
            var result = new LinkedHashMap<String,Object>();
            result.put("asset", scene.getManager().getRelativeAssetPath(scene.getDataObject().getPrimaryFile().getPath()));
            result.put("name", node.getName());
            result.put("size", terrain.getTerrainSize());
            if (operation.equals("sample_terrain_heights")) {
                if (!(node instanceof TerrainQuad quad) || quad instanceof TerrainGrid)
                    throw new IllegalArgumentException("Heightmap sampling requires a finite TerrainQuad");
                result.put("samples", samples(quad, args.get("points")));
                return result;
            }
            result.put("project", scene.getManager().getAssetFolder().getPath());
            result.put("type", node.getClass().getName());
            var path = new java.util.LinkedList<Integer>();
            for (Spatial child = node; child != scene.getRootNode(); child = child.getParent())
                path.addFirst(child.getParent().getChildIndex(child));
            result.put("childIndices", path);
            result.put("worldTranslation", SceneMedia.xyz(node.getWorldTranslation()));
            result.put("worldScale", SceneMedia.xyz(node.getWorldScale()));
            var rotation = node.getWorldRotation();
            result.put("worldRotation", List.of(rotation.getX(),rotation.getY(),rotation.getZ(),rotation.getW()));
            if (node instanceof TerrainQuad quad) {
                result.put("patchSize",quad.getPatchSize());
                TerrainProcessing.inspect(quad,result,SceneProcessing.patches(quad));
                result.put("tiled",quad instanceof TerrainGrid);
            }
            result.put("definition", material == null ? null : material.getMaterialDef().getAssetName());
            result.put("layers", layers(material));
            var blends=new ArrayList<Map<String,Object>>();
            if(material!=null) {
                var gloss=material.getParam("Shininess");
                var projection=material.getParam("useTriPlanarMapping");
                result.put("shininess",gloss==null ? 0f : gloss.getValue());
                result.put("triplanar",projection!=null && Boolean.TRUE.equals(projection.getValue()));
                for(int i=0;i<3;i++) {
                    var p=material.getTextureParam(i==0 ? "AlphaMap" : "AlphaMap_"+i);
                    if(p!=null) {
                        var tex=p.getTextureValue(); var img=tex.getImage();
                        var blend=new LinkedHashMap<String,Object>();
                        blend.put("index",i); blend.put("asset",textureName(tex));
                        if(img!=null){blend.put("width",img.getWidth());blend.put("height",img.getHeight());blend.put("format",img.getFormat().name());}
                        blends.add(blend);
                    }
                }
            }
            result.put("blendMaps",blends);
            result.put("selectedLayer",selected);
            return result;
        });
    }

    private static List<Map<String,Object>> samples(TerrainQuad quad, Object input) {
        if (!(input instanceof List<?> points) || points.isEmpty() || points.size() > 256)
            throw new IllegalArgumentException("Provide between 1 and 256 grid points");
        var scale = quad.getWorldScale();
        if (!Float.isFinite(scale.x) || !Float.isFinite(scale.z) || scale.x == 0 || scale.z == 0)
            throw new IllegalStateException("Invalid horizontal terrain scale");
        int size = quad.getTerrainSize();
        var result = new ArrayList<Map<String,Object>>(points.size());
        for (var point : points) {
            if (!(point instanceof List<?> pair) || pair.size() != 2)
                throw new IllegalArgumentException("Expected [x,z] grid indices");
            int x = index(pair.get(0), size), z = index(pair.get(1), size);
            // TerrainQuad converts offsets back to grid indices using its horizontal world scale.
            float height = quad.getHeightmapHeight(new Vector2f((x-size/2)*scale.x,(z-size/2)*scale.z));
            if (!Float.isFinite(height)) throw new IllegalStateException("Height unavailable at requested vertex");
            result.add(Map.of("x",x,"z",z,"height",height));
        }
        return result;
    }

    static int index(Object value, int size) {
        if (value instanceof Number n && n.doubleValue() == n.intValue() && n.intValue() >= 0 && n.intValue() < size)
            return n.intValue();
        throw new IllegalArgumentException("Expected an integer grid index between 0 and " + (size-1));
    }

    // TerrainEditorController uses the first terrain node in depth-first order.
    static Node firstTerrain(Spatial spatial) {
        if (spatial instanceof Node node) {
            if (node instanceof Terrain) return node;
            for (var child : node.getChildren()) {
                var found = firstTerrain(child);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Object layers(Material material) {
        var layers = new ArrayList<Map<String,Object>>();
        if (material == null) return layers;
        // The native TerrainLighting editor exposes twelve diffuse slots.
        for (int i = 0; i < 12; i++) {
            String suffix = i == 0 ? "" : "_" + i;
            var diffuse = material.getTextureParam("DiffuseMap" + suffix);
            var normal = material.getTextureParam("NormalMap" + suffix);
            if (diffuse == null && normal == null) continue;
            var scale = material.getParam("DiffuseMap_" + i + "_scale");
            var layer = new LinkedHashMap<String,Object>();
            layer.put("index", i);
            layer.put("diffuse", diffuse == null ? null : textureName(diffuse.getTextureValue()));
            layer.put("normal", normal == null ? null : textureName(normal.getTextureValue()));
            layer.put("scale", scale == null ? null : scale.getValue());
            layers.add(layer);
        }
        return layers;
    }

    private static String textureName(Texture texture) {
        return texture.getKey() == null ? texture.getName() : texture.getKey().getName();
    }
}
