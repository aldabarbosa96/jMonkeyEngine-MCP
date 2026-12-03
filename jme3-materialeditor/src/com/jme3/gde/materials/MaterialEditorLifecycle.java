package com.jme3.gde.materials;

import org.openide.modules.ModuleInstall;

/** Release the auxiliary GL context before the core module shuts down SDL. */
public final class MaterialEditorLifecycle extends ModuleInstall {
    @Override public boolean closing() {
        DocumentPreview.stopEngine();
        return true;
    }
    @Override public void uninstalled() {
        DocumentPreview.stopEngine();
    }
}
