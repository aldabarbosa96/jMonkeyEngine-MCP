package com.jme3.gde.materials;

import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Document-scoped controls. Invoke on the event dispatch thread. */
public interface MaterialPreviewControls {
    Map<String,Object> configurePreview(String model, Boolean pbr, Boolean animate);
    CompletableFuture<BufferedImage> previewFrame();
}
