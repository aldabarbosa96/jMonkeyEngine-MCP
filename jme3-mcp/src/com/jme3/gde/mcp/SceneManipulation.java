package com.jme3.gde.mcp;

import com.jme3.collision.CollisionResults;
import com.jme3.gde.core.scene.*;
import com.jme3.gde.scenecomposer.SceneComposerTopComponent;
import com.jme3.math.*;
import com.jme3.scene.*;
import java.util.*;

final class SceneManipulation {
    static com.jme3.collision.CollisionResult pick(SceneApplication app,SceneRequest scene,Map<String,Object> args) {
        var c=app.getCamera();
        float x = coordinate(args,"x",c.getWidth()), y = coordinate(args,"y",c.getHeight());
        var pixel = new Vector2f(x,c.getHeight()-1-y);
        Vector3f near=c.getWorldCoordinates(pixel,0),far=c.getWorldCoordinates(pixel,1);
        var results = new CollisionResults();
        scene.getRootNode().collideWith(new Ray(near,far.subtract(near).normalizeLocal()),results);
        return results.getClosestCollision();
    }
    private static float coordinate(Map<String,Object> a,String key,int limit) {
        if (a.get(key) instanceof Number n && n.doubleValue()>=0 && n.doubleValue()<limit) return n.floatValue();
        throw new IllegalArgumentException(key+" outside viewport");
    }
    static SceneTools.Change transform(SceneApplication app, SceneRequest scene,List<Spatial> targets,Map<String,Object> a,
            java.util.function.Function<Spatial,String> id) {
        var editor = (SceneComposerTopComponent)scene.getRequester();
        var tools = editor.getToolController();
        String operation=SceneTools.string(a,"operation");
        String space=(String)a.getOrDefault("space",tools.getTransformationType().name());
        String axes=(String)a.getOrDefault("axes","xyz");
        if (!Set.of("local","global","camera").contains(space) || !Set.of("x","y","z","xy","xz","yz","xyz").contains(axes))
            throw new IllegalArgumentException("Invalid space or axes");
        boolean toCursor=operation.equals("toCursor");
        if (toCursor==a.containsKey("delta")) throw new IllegalArgumentException("Supply delta only for translate, rotate or scale");
        Vector3f delta=toCursor ? new Vector3f() : SceneTools.vector(a.get("delta"));
        boolean x=axes.contains("x"), y=axes.contains("y"), z=axes.contains("z");
        float neutral=operation.equals("scale") ? 1 : 0;
        delta.set(x?delta.x:neutral,y?delta.y:neutral,z?delta.z:neutral);
        var before = new ArrayList<Transform>();
        var after = new ArrayList<Transform>();
        for (Spatial s : targets) {
            var t=s.getLocalTransform().clone();
            before.add(t.clone());
            var basis=switch(space) {
                case "local" -> s.getWorldRotation();
                case "camera" -> app.getCamera().getRotation();
                default -> Quaternion.IDENTITY;
            };
            var p=s.getParent();
            switch (operation) {
                case "translate","toCursor" -> {
                    var world=toCursor ? tools.getCursorLocation().clone() : s.getWorldTranslation().add(basis.mult(delta));
                    if (!toCursor && tools.isSnapToScene()) {
                        var hits=new CollisionResults();
                        scene.getRootNode().collideWith(new Ray(world,Vector3f.UNIT_Y.negate()),hits);
                        for (var hit:hits) {
                            var g=hit.getGeometry();
                            if (targets.stream().noneMatch(n -> n==g || n instanceof Node node && g.hasAncestor(node))) {
                                world.y=hit.getContactPoint().y;
                                break;
                            }
                        }
                    }
                    var local=p.worldToLocal(world,new Vector3f());
                    if (!toCursor && tools.isSnapToGrid()) local.set(x?(int)local.x:local.x,y?(int)local.y:local.y,z?(int)local.z:local.z);
                    t.setTranslation(local);
                }
                case "rotate" -> {
                    var q=new Quaternion().fromAngles(delta.x,delta.y,delta.z);
                    var world=basis.mult(q).mult(basis.inverse()).mult(s.getWorldRotation());
                    var local=p.getWorldRotation().inverse().mult(world).normalizeLocal();
                    if (tools.isSnapToGrid()) {
                        var angles=local.toAngles(null);
                        if (x) angles[0]=snapAngle(angles[0]);
                        if (y) angles[1]=snapAngle(angles[1]);
                        if (z) angles[2]=snapAngle(angles[2]);
                        local.fromAngles(angles);
                    }
                    t.setRotation(local);
                }
                case "scale" -> {
                    // Express the scaled local axes in the requested basis. jME stores TRS, not shear.
                    var relative=basis.inverse().mult(s.getWorldRotation());
                    if (Math.min(delta.x,Math.min(delta.y,delta.z))<=0) throw new IllegalArgumentException("Scale factors must be positive");
                    var scaledX=relative.mult(Vector3f.UNIT_X).multLocal(delta);
                    var scaledY=relative.mult(Vector3f.UNIT_Y).multLocal(delta);
                    var scaledZ=relative.mult(Vector3f.UNIT_Z).multLocal(delta);
                    var factors=new Vector3f(scaledX.length(),scaledY.length(),scaledZ.length());
                    if (Math.abs(scaledX.dot(scaledY))>1e-5f*factors.x*factors.y
                            || Math.abs(scaledX.dot(scaledZ))>1e-5f*factors.x*factors.z
                            || Math.abs(scaledY.dot(scaledZ))>1e-5f*factors.y*factors.z)
                        throw new IllegalArgumentException("Scale would require shear; choose local axes or a uniform factor");
                    var scale=t.getScale().mult(factors);
                    if (tools.isSnapToGrid()) scale.set(x?(int)Math.max(1,scale.x):scale.x,y?(int)Math.max(1,scale.y):scale.y,z?(int)Math.max(1,scale.z):scale.z);
                    t.setScale(scale);
                }
                default -> throw new IllegalArgumentException("Unknown operation");
            }
            if (!Vector3f.isValidVector(t.getTranslation()) || !Vector3f.isValidVector(t.getScale()))
                throw new IllegalArgumentException("Non-finite result; check parent scale");
            after.add(t);
        }
        var results=new ArrayList<Map<String,Object>>();
        for (int i=0;i<targets.size();i++) {
            var t=after.get(i);
            results.add(Map.of("id",id.apply(targets.get(i)),"translation",xyz(t.getTranslation()),
                    "rotation",t.getRotation().toAngles(null),"scale",xyz(t.getScale())));
        }
        return new SceneTools.Change(operation,targets,() -> apply(targets,after),() -> apply(targets,before),false,null,null,
                Map.of("preview",Boolean.TRUE.equals(a.get("preview")),"objects",results));
    }
    private static List<Float> xyz(Vector3f v) { return List.of(v.x,v.y,v.z); }
    private static float snapAngle(float angle) { return Math.round(angle/FastMath.HALF_PI)*(FastMath.PI/12); }
    private static void apply(List<Spatial> targets,List<Transform> values) {
        for (int i=0;i<targets.size();i++) targets.get(i).setLocalTransform(values.get(i));
    }
}
