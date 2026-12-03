package com.jme3.gde.mcp;

import com.jme3.environment.EnvironmentCamera;
import com.jme3.environment.LightProbeFactory;
import com.jme3.environment.generation.JobProgressAdapter;
import com.jme3.environment.util.EnvMapUtils.GenerationType;
import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.light.LightProbe;
import com.jme3.math.Vector3f;
import com.jme3.scene.Spatial;
import com.jme3.texture.TextureCubeMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Generate off-document, then publish the finished maps as a single native undo edit. */
final class ProbeBake {
    record Result(Spatial owner, LightProbe previous, LightProbe baked) {}
    static Result generate(SceneApplication app, SceneRequest scene, Spatial owner, LightProbe previous,
            Map<String,Object> args) throws Exception {
        if (!baking.compareAndSet(false,true)) throw new IllegalStateException("Another MCP probe bake is running");
        try {
            return capture(app,scene,owner,previous,args);
        } finally {
            baking.set(false);
        }
    }

    private static final java.util.concurrent.atomic.AtomicBoolean baking = new java.util.concurrent.atomic.AtomicBoolean();

    private static Result capture(SceneApplication app, SceneRequest scene, Spatial owner, LightProbe previous,
            Map<String,Object> args) throws Exception {
        var complete = new CompletableFuture<LightProbe>();
        var quality = switch ((String)args.getOrDefault("quality","fast")) {
            case "fast" -> GenerationType.Fast;
            case "high" -> GenerationType.HighQuality;
            default -> throw new IllegalArgumentException("Expected fast or high quality");
        };
        if (args.containsKey("name")) SceneTools.string(args,"name");
        if (args.containsKey("radius") && (!(args.get("radius") instanceof Number n) ||
                !Float.isFinite(n.floatValue()) || n.floatValue() <= 0))
            throw new IllegalArgumentException("Expected positive finite probe radius");
        SceneTools.render(app, () -> {
            SceneTools.requireActive(app,scene);
            var camera = app.getStateManager().getState(EnvironmentCamera.class);
            if (camera == null || !camera.isInitialized() || camera.isBusy()) throw new IllegalStateException("Environment camera unavailable or busy");
            var position = args.containsKey("position") ? SceneTools.vector(args.get("position")) :
                    previous == null ? owner.getWorldTranslation().clone() : previous.getPosition().clone();
            camera.setPosition(position);
            // The camera renders six faces across frames. Closing the document can detach
            // the live root between faces, so give the camera its own spatial hierarchy.
            Spatial snapshot=scene.getRootNode().clone(false);
            snapshot.setLocalTransform(scene.getRootNode().getWorldTransform().clone());
            snapshot.updateGeometricState();
            LightProbeFactory.makeProbe(camera,snapshot,quality,new JobProgressAdapter<LightProbe>() {
                @Override public void done(LightProbe ready) { complete.complete(ready); }
            });
            return null;
        });
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
        while(System.nanoTime()<deadline) {
            SceneRequests.checkCancelled();
            try { return new Result(owner,previous,complete.get(200,TimeUnit.MILLISECONDS)); }
            catch(java.util.concurrent.TimeoutException waiting) { /* allow cancellation between polls */ }
        }
        throw new java.util.concurrent.TimeoutException("Probe generation timed out before publication");
    }

    private record Maps(TextureCubeMap texture, Vector3f[] coefficients, int levels, boolean ready) {
        Maps(LightProbe probe) { this(probe.getPrefilteredEnvMap(),probe.getShCoeffs(),probe.getNbMipMaps(),probe.isReady()); }
        void apply(LightProbe probe) {
            probe.setPrefilteredMap(texture);
            probe.setShCoeffs(coefficients);
            probe.setNbMipMaps(levels);
            probe.setReady(ready);
        }
    }

    static SceneTools.Change edit(SceneProperties properties, Map<String,Object> args, Spatial owner, Result result) {
        if (owner != result.owner()) throw new IllegalStateException("Probe owner changed during bake");
        var baked = result.baked();
        if (!baked.isReady()) throw new IllegalStateException("Probe generation failed");
        var previous = result.previous();
        if (previous!=null && previous.getAreaType()==LightProbe.AreaType.OrientedBox && args.containsKey("radius"))
            throw new IllegalArgumentException("Use extents to size an oriented box probe");
        var probe = previous == null ? baked : properties.probe(owner,SceneTools.string(args,"lightId"));
        if (previous != null && previous != probe) throw new IllegalStateException("Probe changed during bake");
        var oldMaps = new Maps(probe);
        var maps = new Maps(baked);
        var oldPos = probe.getPosition().clone();
        var position = baked.getPosition().clone();
        float oldRadius = probe.getArea().getRadius();
        float radius = ((Number)args.getOrDefault("radius",previous == null ? 10f : oldRadius)).floatValue();
        String oldName = probe.getName();
        String name = (String)args.getOrDefault("name",previous == null ? "LightProbe" : oldName);
        return new SceneTools.Change(properties.id(probe),List.of(owner),() -> {
            maps.apply(probe);
            probe.setPosition(position);
            if (probe.getAreaType()==LightProbe.AreaType.Spherical) probe.getArea().setRadius(radius);
            probe.setName(name);
            if (previous == null) owner.addLight(probe);
        }, () -> {
            if (previous == null) owner.removeLight(probe);
            else {
                oldMaps.apply(probe);
                probe.setPosition(oldPos);
                if (probe.getAreaType()==LightProbe.AreaType.Spherical) probe.getArea().setRadius(oldRadius);
                probe.setName(oldName);
            }
        },true);
    }
}
