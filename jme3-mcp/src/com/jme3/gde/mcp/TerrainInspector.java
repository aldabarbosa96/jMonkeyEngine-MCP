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
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;

final class TerrainInspector {
    static Object inspect() throws Exception {
        var app = SceneTools.onEdt(SceneApplication::getApplication);
        var scene = SceneTools.onEdt(() -> {
            var current = app.getCurrentSceneRequest();
            if (current == null || !(current.getRequester() instanceof TopComponent editor)
                    || !"TerrainEditorTopComponent".equals(WindowManager.getDefault().findTopComponentID(editor))) {
                throw new IllegalStateException("Open a scene in Terrain Editor");
            }
            return current;
        });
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
            result.put("definition", material == null ? null : material.getMaterialDef().getAssetName());
            result.put("layers", layers(material));
            return result;
        });
    }

    // TerrainEditorController uses the first terrain node in depth-first order.
    private static Node firstTerrain(Spatial spatial) {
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
