package com.jme3.gde.terraineditor.api;

import com.jme3.gde.core.sceneexplorer.nodes.AbstractSceneExplorerNode;
import com.jme3.gde.terraineditor.tools.*;
import com.jme3.math.Vector3f;

/** One render-thread stamp using the same actions as the interactive sculpt tools.
 * The caller owns grouping, document modification and history for the complete stroke. */
public enum TerrainBrush {
    raise, lower, smooth, level, rough, slope;

    public void stamp(AbstractSceneExplorerNode root, Vector3f center, float radius, float strength,
            Vector3f reference, Vector3f end, boolean precise, boolean contain,
            float lacunarity, int octaves, float density) {
        var shape = TerrainTool.Meshes.Sphere;
        AbstractTerrainToolAction action = switch (this) {
            case raise, lower -> new RaiseTerrainToolAction(center,radius,this == lower ? -strength : strength,shape);
            case smooth -> new SmoothTerrainToolAction(center,radius,strength,shape);
            case level -> new LevelTerrainToolAction(center,radius,strength,reference,precise,shape);
            case slope -> new SlopeTerrainToolAction(center,reference,end,radius,strength,precise,contain,shape);
            case rough -> {
                var params = new RoughExtraToolParams();
                params.lacunarity = lacunarity;
                params.octaves = octaves;
                params.scale = density;
                yield new RoughTerrainToolAction(center,radius,strength,params);
            }
        };
        action.doActionPerformed(root,null,false);
    }
}
