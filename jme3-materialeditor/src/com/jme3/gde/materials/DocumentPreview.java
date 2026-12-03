package com.jme3.gde.materials;

import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.asset.*;
import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.core.scene.PreviewRequest;
import com.jme3.gde.core.scene.ScenePreviewProcessor;
import com.jme3.gde.core.editor.icons.Icons;
import com.jme3.light.LightProbe;
import com.jme3.material.Material;
import com.jme3.math.Vector3f;
import com.jme3.scene.Spatial;
import com.jme3.system.AppSettings;
import com.jme3.system.JmeContext;
import java.awt.EventQueue;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import javax.swing.ImageIcon;
import javax.swing.JLabel;

/** Native document thumbnails keep rendering even when the main LWJGL Canvas tab is hidden. */
public final class DocumentPreview implements com.jme3.gde.core.scene.SceneListener {

    private static Engine shared;
    private static int clients;
    private final com.jme3.app.Application engine;
    private final com.jme3.gde.core.scene.SceneApplication scene;
    private final JLabel label;
    private final Assets assets;
    private final String path;
    private PreviewModels models;
    private LightProbe probe;
    private Material material;
    private String loadedSource;
    private volatile long generation;
    private CompletableFuture<BufferedImage> frame;
    private boolean closed;

    public DocumentPreview(JLabel label, ProjectAssetManager project, String path) {
        this.label = label;
        this.path = path;
        assets = new Assets(project);
        scene = com.jme3.gde.core.scene.SceneApplication.getApplication();
        if (!(scene.getContext() instanceof com.jme3.system.JmeCanvasContext)) {
            engine = scene;
            scene.addSceneListener(this);
            return;
        }
        synchronized (DocumentPreview.class) {
            if (shared == null) {
                shared = new Engine();
                var settings = new AppSettings(true);
                settings.setResolution(200, 200);
                settings.setRenderer(AppSettings.LWJGL_OPENGL32);
                settings.setFrameRate(30);
                settings.setAudioRenderer(null);
                settings.setUseInput(false);
                shared.setSettings(settings);
                shared.setShowSettings(false);
                shared.setPauseOnLostFocus(false);
                shared.start(JmeContext.Type.OffscreenSurface, false);
            }
            engine = shared;
            var active = shared;
            if (clients++ == 0) active.enqueue(() -> active.setSpeed(1));
        }
    }

    static void stopEngine() {
        Engine stopping;
        synchronized (DocumentPreview.class) {
            stopping = shared;
            shared = null;
            clients = 0;
        }
        if (stopping != null) stopping.stop(true);
    }

    private static final class Assets extends DesktopAssetManager {
        final ProjectAssetManager project;
        Assets(ProjectAssetManager project) {
            super(true);
            this.project = project;
            addClassLoader(DocumentPreview.class.getClassLoader());
            registerLocator("/", ProjectLocator.class);
        }
    }

    /** Delegate raw bytes to the project while keeping GPU-backed assets local to this context. */
    public static final class ProjectLocator implements AssetLocator {
        public void setRootPath(String ignored) {}
        public AssetInfo locate(AssetManager manager, AssetKey key) {
            var original = ((Assets)manager).project.locateAsset(key);
            if (original == null) return null;
            return new AssetInfo(manager, key) {
                @Override public java.io.InputStream openStream() { return original.openStream(); }
            };
        }
    }

    private static final class Engine extends SimpleApplication {
        ScenePreviewProcessor processor;
        Engine() { super(new AppState[0]); }
        @Override public void simpleInitApp() {
            assetManager.addClassLoader(DocumentPreview.class.getClassLoader());
            viewPort.setEnabled(false);
            guiViewPort.setEnabled(false);
            processor = new ScenePreviewProcessor(renderManager, request -> {
                var job = (Job)request.getRequester();
                job.owner.publish(job, request.getImage(), null);
            });
            processor.setupPreviewView();
        }
    }

    private record Job(DocumentPreview owner, long generation, CompletableFuture<BufferedImage> result) {}

    /** Called on the EDT. Ignore both stale renders and stale errors after a newer document edit. */
    public void render(String source, MaterialPreviewRenderer.DisplayType shape, boolean pbr, boolean animationTick) {
        if (closed || (animationTick && frame != null && !frame.isDone())) return;
        if (frame != null && !frame.isDone()) frame.completeExceptionally(new IllegalStateException("Preview superseded"));
        frame = new CompletableFuture<>();
        var job = new Job(this, ++generation, frame);
        int width = label.getWidth() > 0 ? label.getWidth() : 200;
        int height = label.getHeight() > 0 ? label.getHeight() : 194;
        engine.enqueue(() -> {
            if (job.generation != generation) return;
            try {
                if (models == null) models = new PreviewModels(engine.getAssetManager());
                Spatial spatial = models.model(shape);
                if (!source.equals(loadedSource)) {
                    assets.clearCache();
                    var bytes = source.getBytes(StandardCharsets.UTF_8);
                    material = assets.loadAssetFromStream(new MaterialKey(path), new ByteArrayInputStream(bytes));
                    loadedSource = source;
                }
                spatial.setMaterial(material);
                if (probe != null) spatial.removeLight(probe);
                if (pbr) {
                    if (probe == null) probe = (LightProbe)engine.getAssetManager()
                            .loadModel("com/jme3/gde/core/sceneviewer/pbrenv.j3o").getLocalLightList().get(0);
                    spatial.addLight(probe);
                }
                engine.getRenderManager().preloadScene(spatial);
                var request = new PreviewRequest(job, spatial, width, height);
                request.getCameraRequest().setLocation(new Vector3f(0, 0, 7));
                request.getCameraRequest().setLookAt(Vector3f.ZERO, Vector3f.UNIT_Y);
                if (engine == scene) scene.createPreview(request);
                else ((Engine)engine).processor.addRequest(request);
            } catch (RuntimeException ex) {
                loadedSource = null;
                publish(job, null, ex);
            }
        });
    }

    private void publish(Job job, BufferedImage image, RuntimeException error) {
        EventQueue.invokeLater(() -> {
            if (job.generation != generation) return;
            label.setIcon(error == null ? new ImageIcon(image) : Icons.error);
            if (error == null) job.result.complete(image);
            else job.result.completeExceptionally(error);
        });
    }

    public CompletableFuture<BufferedImage> frame() { return frame; }

    @Override public void sceneOpened(com.jme3.gde.core.scene.SceneRequest request) {}
    @Override public void sceneClosed(com.jme3.gde.core.scene.SceneRequest request) {}
    @Override public void previewCreated(PreviewRequest request) {
        if (request.getRequester() instanceof Job job && job.owner == this)
            publish(job, request.getImage(), null);
    }

    public void close() {
        if (closed) return;
        closed = true;
        generation++;
        if (frame != null) frame.cancel(false);
        if (engine == scene) {
            scene.removeSceneListener(this);
            return;
        }
        synchronized (DocumentPreview.class) {
            if (engine == shared && --clients == 0) {
                var idle = shared;
                idle.enqueue(() -> idle.setSpeed(0));
            }
        }
    }
}
