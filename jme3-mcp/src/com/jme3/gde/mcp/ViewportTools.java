package com.jme3.gde.mcp;

import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.gde.core.scene.controller.toolbars.CameraToolbar;
import com.jme3.gde.core.util.CameraUtil.View;
import com.jme3.gde.scenecomposer.ComposerCameraController;
import com.jme3.gde.scenecomposer.SceneComposerToolController;
import com.jme3.gde.scenecomposer.SceneComposerTopComponent;
import com.jme3.math.Vector3f;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ViewportTools {
    static final Set<String> NAMES = Set.of("get_viewport","set_viewport_options","set_scene_cursor","set_viewport_camera","navigate_viewport");

    static Object call(SceneApplication app, SceneRequest scene, String name, Map<String,Object> args) throws Exception {
        if (!name.equals("get_viewport") && args.isEmpty()) throw new IllegalArgumentException("Specify a viewport change");
        return SceneTools.onEdt(() -> {
            var editor = (SceneComposerTopComponent) scene.getRequester();
            if (app.getCurrentSceneRequest() != scene) throw new IllegalStateException("Scene changed");
            var tools = editor.getToolController();
            var camera = editor.getComposerCameraController();
            if (tools == null || camera == null) throw new IllegalStateException("Viewport not ready");
            if (name.equals("set_viewport_camera") && args.containsKey("view")) {
                if (args.size() != 1) throw new IllegalArgumentException("Apply a named view separately from pose or lens settings");
                View view = switch (SceneTools.string(args,"view")) {
                    case "front" -> View.Front;
                    case "back" -> View.Back;
                    case "left" -> View.Left;
                    case "right" -> View.Right;
                    case "top" -> View.Top;
                    case "bottom" -> View.Bottom;
                    default -> throw new IllegalArgumentException("Unknown native camera view");
                };
                SceneTools.render(app, () -> {
                    SceneTools.requireActive(app,scene);
                    if (camera.getCamera().getLocation().distanceSquared(camera.getOrbitFocus()) < 1e-12f)
                        throw new IllegalArgumentException("Move the camera away from its orbit focus first");
                    return null;
                });
                // The native action updates Swing immediately and queues the render change.
                camera.switchToView(view);
            }
            var state = SceneTools.render(app, () -> {
                SceneTools.requireActive(app,scene);
                switch (name) {
                    case "navigate_viewport" -> navigate(camera,tools,args);
                    case "set_viewport_options" -> Options.patch(tools,args).apply(tools);
                    case "set_scene_cursor" -> setCursor(tools,args);
                    case "set_viewport_camera" -> {
                        if (!args.containsKey("view")) setCamera(camera,args);
                    }
                }
                return new State(Options.read(tools), vector(tools.getCursorLocation()), cameraState(camera));
            });
            if (name.equals("set_viewport_options")) state.options.sync(editor);
            if (name.equals("set_viewport_camera") || name.equals("navigate_viewport")) {
                var toolbar = CameraToolbar.getInstance();
                if (args.containsKey("lookAt") || args.containsKey("position") || name.equals("navigate_viewport")) toolbar.switchToView(View.User);
                boolean ortho = state.camera.get("projection").equals("orthographic");
                toolbar.toggleOrthoMode(ortho);
                if (!ortho) editor.syncPerspectiveControls(Math.round((float)state.camera.get("fov")),
                        (float)state.camera.get("near"),(float)state.camera.get("far"));
            }
            return Map.of("options",state.options.fields(),"cursor",state.cursor,"camera",state.camera);
        });
    }

    private record State(Options options, List<Float> cursor, Map<String,Object> camera) {}

    private record Options(SceneComposerToolController.EditMode tool, SceneComposerToolController.TransformationType space,
            boolean grid, boolean outline, boolean snapGrid, boolean snapScene, boolean pickGeometry, boolean pickTerrain) {
        static Options read(SceneComposerToolController t) {
            return new Options(t.getEditMode(),t.getTransformationType(),t.isGridVisible(),t.isSelectionVisible(),
                    t.isSnapToGrid(),t.isSnapToScene(),t.isSelectGeometries(),t.isSelectTerrain());
        }
        static Options patch(SceneComposerToolController t, Map<String,Object> a) {
            return new Options(a.containsKey("tool") ? SceneComposerToolController.EditMode.valueOf(SceneTools.string(a,"tool")) : t.getEditMode(),
                    a.containsKey("space") ? SceneComposerToolController.TransformationType.valueOf(SceneTools.string(a,"space")) : t.getTransformationType(),
                    flag(a,"grid",t.isGridVisible()),flag(a,"selectionOutline",t.isSelectionVisible()),
                    flag(a,"snapGrid",t.isSnapToGrid()),flag(a,"snapScene",t.isSnapToScene()),
                    flag(a,"pickGeometry",t.isSelectGeometries()),flag(a,"pickTerrain",t.isSelectTerrain()));
        }
        void apply(SceneComposerToolController t) {
            t.setTransformationType(space);
            if (tool != t.getEditMode()) t.setEditMode(tool);
            if (grid != t.isGridVisible()) t.doSetShowGrid(grid);
            if (outline != t.isSelectionVisible()) t.doSetShowSelection(outline);
            t.setSnapToGrid(snapGrid);
            t.setSnapToScene(snapScene);
            t.setSelectGeometries(pickGeometry);
            t.setSelectTerrain(pickTerrain);
        }
        void sync(SceneComposerTopComponent editor) {
            editor.syncViewportControls(tool.name(),space.name(),grid,outline,snapGrid,snapScene,pickGeometry,pickTerrain);
        }
        Map<String,Object> fields() {
            return Map.of("tool",tool.name(),"space",space.name(),"grid",grid,"selectionOutline",outline,
                    "snapGrid",snapGrid,"snapScene",snapScene,"pickGeometry",pickGeometry,"pickTerrain",pickTerrain);
        }
    }

    private static boolean flag(Map<String,Object> args,String key,boolean fallback) {
        if (args.getOrDefault(key,fallback) instanceof Boolean b) return b;
        throw new IllegalArgumentException("Expected boolean for " + key);
    }

    private static void setCursor(SceneComposerToolController t,Map<String,Object> args) {
        if (args.size() == 1 && args.containsKey("position")) {
            t.doSetCursorLocation(SceneTools.vector(args.get("position")));
        } else if (args.size() == 1 && Boolean.TRUE.equals(args.get("toSelection"))) {
            if (t.getSelectedSpatial() == null) throw new IllegalStateException("Select an object first");
            t.doSetCursorLocation(t.getSelectedSpatial().getWorldTranslation().clone());
        } else throw new IllegalArgumentException("Specify position or toSelection=true");
    }

    private static Map<String,Object> cameraState(ComposerCameraController controller) {
        var c = controller.getCamera();
        var result = new LinkedHashMap<String,Object>();
        result.put("position",vector(c.getLocation()));
        result.put("direction",vector(c.getDirection()));
        result.put("focus",vector(controller.getOrbitFocus()));
        result.put("projection",c.isParallelProjection() ? "orthographic" : "perspective");
        result.put("fov",c.isParallelProjection() ? null : c.getFov());
        result.put("near",c.getFrustumNear());
        result.put("far",c.getFrustumFar());
        return result;
    }

    private static List<Float> vector(Vector3f v) { return List.of(v.x,v.y,v.z); }

    private static float number(Map<String,Object> args,String key,float fallback) {
        if (args.getOrDefault(key,fallback) instanceof Number n && Float.isFinite(n.floatValue())) return n.floatValue();
        throw new IllegalArgumentException("Expected finite number for " + key);
    }

    private static void setCamera(ComposerCameraController controller, Map<String,Object> a) {
        var c = controller.getCamera();
        boolean ortho = c.isParallelProjection();
        if (a.containsKey("projection")) {
            ortho = switch (SceneTools.string(a,"projection")) {
                case "perspective" -> false;
                case "orthographic" -> true;
                default -> throw new IllegalArgumentException("Unknown projection");
            };
        }
        boolean lens = a.containsKey("fov") || a.containsKey("near") || a.containsKey("far");
        if (lens && ortho) throw new IllegalArgumentException("Lens parameters require perspective projection");
        // These are the native controller's defaults when leaving orthographic mode.
        float near = number(a,"near",c.isParallelProjection() ? 1f : c.getFrustumNear());
        float far = number(a,"far",c.isParallelProjection() ? 1000f : c.getFrustumFar());
        float fov = number(a,"fov",c.isParallelProjection() ? 45f : c.getFov());
        if (lens && (!(near > 0 && far > near && fov > 0 && fov < 180)
                || (a.containsKey("fov") && fov != Math.rint(fov))))
            throw new IllegalArgumentException("Expected 0 < near < far and integer FOV from 1 to 179 degrees");
        Vector3f pos = a.containsKey("position") ? SceneTools.vector(a.get("position")) : c.getLocation().clone();
        Vector3f target = a.containsKey("lookAt") ? SceneTools.vector(a.get("lookAt")) : controller.getOrbitFocus();
        boolean pose = a.containsKey("position") || a.containsKey("lookAt");
        var direction = target.subtract(pos);
        if ((pose || ortho != c.isParallelProjection()) &&
                (!Float.isFinite(direction.lengthSquared()) || direction.lengthSquared() < 1e-12f))
            throw new IllegalArgumentException("Camera and focus must be distinct");
        if (pose) {
            c.setLocation(pos);
            direction.normalizeLocal();
            c.lookAtDirection(direction,Math.abs(direction.y) > .9999f ? Vector3f.UNIT_Z : Vector3f.UNIT_Y);
            controller.doSetCamFocus(target);
        }
        controller.setParallelProjection(ortho);
        if (lens) c.setFrustumPerspective(fov,(float)c.getWidth()/c.getHeight(),near,far);
    }

    private static void navigate(ComposerCameraController controller,SceneComposerToolController tools,Map<String,Object> args) {
        var c=controller.getCamera();
        var focus=controller.getOrbitFocus();
        var offset=c.getLocation().subtract(focus);
        Vector3f position;
        switch (SceneTools.string(args,"motion")) {
            case "focusCursor" -> {
                if (args.size()!=1) throw new IllegalArgumentException("focusCursor takes no delta");
                focus=tools.getCursorLocation().clone();
                position=focus.add(offset);
            }
            case "pan" -> {
                var delta=c.getRotation().mult(SceneTools.vector(args.get("delta")));
                focus=focus.add(delta);
                position=c.getLocation().add(delta);
            }
            case "orbit" -> {
                var angles=SceneTools.vector(args.get("delta"));
                if (angles.z!=0) throw new IllegalArgumentException("Use [yaw,pitch,0] radians");
                var yaw=new com.jme3.math.Quaternion().fromAngleAxis(angles.x,Vector3f.UNIT_Y);
                var pitch=new com.jme3.math.Quaternion().fromAngleAxis(angles.y,c.getLeft());
                position=focus.add(yaw.mult(pitch.mult(offset)));
            }
            case "zoom" -> {
                float factor=number(args,"factor",Float.NaN);
                if (!(factor>0) || args.size()!=2) throw new IllegalArgumentException("Supply a positive zoom factor");
                if (c.isParallelProjection()) {
                    float right=c.getFrustumRight()/factor, top=c.getFrustumTop()/factor;
                    if (!(right>0 && top>0 && Float.isFinite(right) && Float.isFinite(top))) throw new IllegalArgumentException("Zoom out of range");
                    c.setFrustum(c.getFrustumNear(),c.getFrustumFar(),-right,right,top,-top);
                    return;
                }
                position=focus.add(offset.divide(factor));
            }
            default -> throw new IllegalArgumentException("Invalid motion");
        }
        setCamera(controller,Map.of("position",vector(position),"lookAt",vector(focus)));
    }
}
