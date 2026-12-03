package com.jme3.gde.mcp;

import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.post.SceneProcessor;
import com.jme3.profile.AppProfiler;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.texture.FrameBuffer;
import com.jme3.texture.Image.Format;
import com.jme3.util.BufferUtils;
import com.jme3.util.Screenshots;
import io.modelcontextprotocol.spec.McpSchema.ImageContent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

/** One-shot readback after the SDK's main, overlay and GUI views have rendered. */
final class ViewportCapture implements SceneProcessor {
    private final CompletableFuture<BufferedImage> frame = new CompletableFuture<>();
    private final SceneApplication app;
    private final SceneRequest scene;
    private ViewPort viewport;

    private ViewportCapture(SceneApplication app, SceneRequest scene) {
        this.app = app;
        this.scene = scene;
    }

    static ImageContent capture(SceneApplication app, SceneRequest scene) throws Exception {
        var capture = new ViewportCapture(app, scene);
        SceneTools.render(app, () -> {
            SceneTools.requireActive(app, scene);
            app.getGuiViewPort().addProcessor(capture);
            return null;
        });
        try {
            var image = capture.frame.get(5, TimeUnit.SECONDS);
            var bytes = new ByteArrayOutputStream();
            ImageIO.write(image, "png", bytes);
            return new ImageContent(null, Base64.getEncoder().encodeToString(bytes.toByteArray()), "image/png", null);
        } finally {
            capture.frame.cancel(false);
            app.enqueue(() -> app.getGuiViewPort().removeProcessor(capture));
        }
    }

    @Override public void initialize(RenderManager manager, ViewPort view) { viewport = view; }
    @Override public boolean isInitialized() { return viewport != null; }
    @Override public void postFrame(FrameBuffer output) {
        if (frame.isDone()) return;
        try {
            SceneTools.requireActive(app, scene);
            int w = output == null ? viewport.getCamera().getWidth() : output.getWidth();
            int h = output == null ? viewport.getCamera().getHeight() : output.getHeight();
            if (w <= 0 || h <= 0 || (long) w * h > 16777216) throw new IllegalStateException("Unsupported viewport size");
            var pixels = BufferUtils.createByteBuffer(w * h * 4);
            try {
                app.getRenderer().readFrameBufferWithFormat(output, pixels, Format.BGRA8);
                var image = new BufferedImage(w, h, BufferedImage.TYPE_4BYTE_ABGR);
                Screenshots.convertScreenShot(pixels, image);
                frame.complete(image);
            } finally {
                BufferUtils.destroyDirectBuffer(pixels);
            }
        } catch (RuntimeException ex) {
            frame.completeExceptionally(ex);
        }
    }
    @Override public void reshape(ViewPort vp, int width, int height) {}
    @Override public void preFrame(float tpf) {}
    @Override public void postQueue(RenderQueue queue) {}
    @Override public void cleanup() {}
    @Override public void setProfiler(AppProfiler profiler) {}
}
