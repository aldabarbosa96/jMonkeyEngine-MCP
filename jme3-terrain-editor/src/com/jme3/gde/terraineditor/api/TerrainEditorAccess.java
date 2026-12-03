package com.jme3.gde.terraineditor.api;

import com.jme3.gde.core.assets.AssetDataObject;
import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.terraineditor.TerrainEditorTopComponent;
import com.jme3.scene.Spatial;
import java.awt.EventQueue;

/** Opens a preloaded document using the native terrain editor and its controllers. */
public final class TerrainEditorAccess {
    private TerrainEditorAccess() {}

    public static boolean owns(Object requester) {
        return requester instanceof TerrainEditorTopComponent;
    }

    public static int selectedLayer(Object requester) { return ((TerrainEditorTopComponent)requester).selectedLayer(); }
    public static void refreshLayers(Object requester,int layer) { ((TerrainEditorTopComponent)requester).refreshLayers(layer); }
    public static void markPaint(Object requester,int layer) { ((TerrainEditorTopComponent)requester).markPaint(layer); }
    public static void save(Object requester) throws java.io.IOException { ((TerrainEditorTopComponent)requester).saveTerrainDocument(); }

    public static void open(Spatial asset, AssetDataObject document, ProjectAssetManager manager) {
        if (!EventQueue.isDispatchThread()) throw new IllegalStateException("Open on the event dispatch thread");
        manager.clearCache();
        TerrainEditorTopComponent.findInstance().openScene(asset, document, manager);
    }
}
