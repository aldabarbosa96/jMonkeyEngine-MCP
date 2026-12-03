package com.jme3.gde.core.sceneexplorer.nodes.actions;

import com.jme3.asset.AssetManager;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import java.util.Map;

/** Headless entry point for the optional navigation wizard, operating on a detached subtree. */
public interface NavigationMeshBuilder {
    Spatial buildNavigation(Node input, AssetManager manager, Map<String,Object> settings);
}
