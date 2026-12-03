package com.jme3.gde.materials;

import com.jme3.material.Material;
import java.io.IOException;

/** An edit to the current editor buffer, with resolved materials for preview and undo.
 * Call on the Swing event thread. The editor rejects changes based on stale text. */
@FunctionalInterface
public interface MaterialDocumentEdit {
    void replace(String expected, String replacement, Material before, Material after) throws IOException;
}
